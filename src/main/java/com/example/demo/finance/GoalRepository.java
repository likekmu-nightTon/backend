package com.example.demo.finance;

import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.common.month.Months;
import com.example.demo.finance.Finance.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.TreeSet;

import static com.example.demo.common.error.ErrorCode.*;

@Repository
public class GoalRepository {
    private final JdbcTemplate jdbc;

    public GoalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // 월 잠금을 획득한 뒤에만 실행한다. 최초 변경이 실패하면 기존 단일 목표도 그대로 남는다.
    public void migrate(String month) {
        int moved = jdbc.update("""
                INSERT INTO goal_accounts
                    (`month`, goal_id, main_slot, category, name, target_date, target_amount, opening_saved, monthly_saving)
                SELECT `month`, 1, 1, 'OTHER', name, target_date, target_amount, saved_amount, monthly_saving
                  FROM savings_goals WHERE `month` = ?
                """, month);
        if (moved == 1) jdbc.update("DELETE FROM savings_goals WHERE `month` = ?", month);
    }

    public List<Account> accounts(String month) {
        // 추가 수입은 수입 행 자체가 적립 근거다. 별도 사본 없이 수정·삭제 시 잔액도 함께 변경된다.
        return jdbc.query("""
                SELECT goal_id, main_slot, category, name, target_date, target_amount, opening_saved, monthly_saving,
                       COALESCE(origin_month, g.`month`) AS first_month,
                       COALESCE((SELECT SUM(amount) FROM additional_incomes i
                           WHERE i.`month` = g.`month` AND i.goal_id = g.goal_id), 0) +
                       COALESCE((SELECT SUM(amount) FROM goal_deposits d
                           WHERE d.`month` = g.`month` AND d.goal_id = g.goal_id), 0) AS deposited
                  FROM goal_accounts g WHERE g.`month` = ?
                UNION ALL
                SELECT 1, 1, 'OTHER', name, target_date, target_amount, saved_amount, monthly_saving, `month`, 0
                  FROM savings_goals WHERE `month` = ?
                ORDER BY main_slot DESC, goal_id
                """, (rs, row) -> {
            long deposited = rs.getLong("deposited");
            var goal = new Goal(rs.getString("name"), rs.getObject("target_date", LocalDate.class),
                    rs.getLong("target_amount"), MoneyLimits.add(rs.getLong("opening_saved"), deposited, "savedAmount"),
                    rs.getLong("monthly_saving"));
            return new Account(rs.getLong("goal_id"), GoalCategory.valueOf(rs.getString("category")), goal, deposited, rs.getString("first_month"));
        }, month, month);
    }

    Account require(String month, long id) {
        return accounts(month).stream().filter(a -> a.goalId() == id).findFirst()
                .orElseThrow(() -> new ApiException(NOT_FOUND, "해당 월에 목표가 없습니다.", "goalId"));
    }

    // 이월한 목표 ID와 새 월의 버전이 겹칠 때 서로 다른 목표를 같은 ID로 만들지 않는다.
    long nextId(String month, long version) {
        Long max = jdbc.queryForObject("""
                SELECT COALESCE(MAX(goal_id),0) FROM goal_accounts
                WHERE `month` = ?
                """, Long.class, month);
        return Math.max(version, Math.incrementExact(max));
    }

    /** 월 최초 저장 때 최근 계획의 목표를 이어받는다. 과거의 실제 잔액만 이월한다. */
    public void initialize(String month, Goal requested) {
        var previous = jdbc.queryForList("""
                SELECT `month` FROM monthly_plans WHERE `month` < ? ORDER BY `month` DESC LIMIT 1 FOR UPDATE
                """, String.class, month);
        var carried = previous.isEmpty() ? List.<Account>of() : accounts(previous.getFirst());
        boolean reuse = !carried.isEmpty() && requested != null
                && requested.name().equals(carried.getFirst().goal().name())
                && java.util.Objects.equals(requested.targetDate(), carried.getFirst().goal().targetDate());
        for (var account : carried) {
            boolean first = account == carried.getFirst();
            Goal source = account.goal();
            Goal goal = first && reuse ? requested : source;
            boolean primary = first && (requested == null || reuse);
            jdbc.update("""
                    INSERT INTO goal_accounts (`month`, goal_id, origin_month, main_slot, category, name,
                        target_date, target_amount, opening_saved, monthly_saving)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, month, account.goalId(), account.originMonth(), primary ? 1 : null, account.category().name(),
                    goal.name(), goal.targetDate(), goal.targetAmount(), source.savedAmount(),
                    first && reuse ? requested.monthlySaving() : 0L);
        }
        if (requested != null && !reuse) create(month, nextId(month, 1), GoalCategory.OTHER, requested, true);
    }

    /** 월말 자동 적립, 과거 수입 정정 등으로 후속 월의 시작 잔액이 바뀌면 버전도 갱신한다. */
    public void propagate(String month, List<Account> before) {
        if (before.isEmpty()) return;
        var after = accounts(month);
        var changedMonths = new TreeSet<String>();
        for (var old : before) {
            var updated = after.stream().filter(a -> a.goalId() == old.goalId()).findFirst();
            if (updated.isEmpty()) continue;
            long delta = updated.get().goal().savedAmount() - old.goal().savedAmount();
            if (delta == 0) continue;
            var months = jdbc.queryForList("""
                    SELECT `month` FROM goal_accounts
                    WHERE origin_month = ? AND goal_id = ? AND `month` > ? ORDER BY `month` FOR UPDATE
                    """, String.class, old.originMonth(), old.goalId(), month);
            for (String later : months) {
                if (changedMonths.add(later)) {
                    jdbc.update("UPDATE monthly_plans SET version = version + 1 WHERE `month` = ?", later);
                }
                int changed = jdbc.update("""
                        UPDATE goal_accounts SET opening_saved = opening_saved + ?
                        WHERE `month` = ? AND goal_id = ? AND opening_saved + ? BETWEEN 0 AND ?
                        """, delta, later, old.goalId(), delta, MoneyLimits.MAX_WON);
                if (changed != 1) throw new ApiException(INVALID_AMOUNT, "이월 잔액의 한도를 확인해 주세요.", "savedAmount");
            }
        }
        // 이월 잔액과 해당 월 자체 적립액을 더한 결과까지 검증한다.
        for (String later : changedMonths) accounts(later);
    }

    void create(String month, long id, GoalCategory category, Goal goal, boolean primary) {
        jdbc.update("""
                INSERT INTO goal_accounts
                    (`month`, goal_id, main_slot, category, name, target_date, target_amount, opening_saved, monthly_saving)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, month, id, primary ? 1 : null, category.name(), goal.name(), goal.targetDate(),
                goal.targetAmount(), goal.savedAmount(), goal.monthlySaving());
    }

    void edit(String month, Account existing, GoalCategory category, Goal goal) {
        long opening = goal.savedAmount() - existing.deposited();
        if (!month.equals(existing.originMonth()) && goal.savedAmount() != existing.goal().savedAmount()) {
            throw new ApiException(INVALID_AMOUNT, "이월 잔액은 원래 월에서 정정하거나 적립 API를 사용해 주세요.", "savedAmount");
        }
        if (opening < 0) {
            throw new ApiException(INVALID_AMOUNT, "목표 잔액을 이번 달 적립 내역보다 작게 설정할 수 없습니다.", "savedAmount");
        }
        jdbc.update("""
                UPDATE goal_accounts SET category = ?, name = ?, target_date = ?, target_amount = ?,
                       opening_saved = ?, monthly_saving = ? WHERE `month` = ? AND goal_id = ?
                """, category.name(), goal.name(), goal.targetDate(), goal.targetAmount(), opening,
                goal.monthlySaving(), month, existing.goalId());
    }

    void selectPrimary(String month, long id) {
        require(month, id);
        jdbc.update("UPDATE goal_accounts SET main_slot = NULL WHERE `month` = ? AND main_slot = 1", month);
        jdbc.update("UPDATE goal_accounts SET main_slot = 1 WHERE `month` = ? AND goal_id = ?", month, id);
    }

    void delete(String month, long id) {
        var account = require(month, id);
        if (account.deposited() != 0 || jdbc.queryForObject(
                "SELECT COUNT(*) FROM automatic_savings WHERE `month` = ? AND goal_id = ?", Integer.class, month, id) > 0) {
            throw new ApiException(INVALID_OPTION, "적립 이력이나 자동 저축이 연결된 목표는 삭제할 수 없습니다.", "goalId");
        }
        jdbc.update("DELETE FROM goal_accounts WHERE `month` = ? AND goal_id = ?", month, id);
        var rest = accounts(month);
        if (!rest.isEmpty()) selectPrimary(month, rest.getFirst().goalId());
    }

    public void savePrimary(String month, long version, Goal goal) {
        var accounts = accounts(month);
        if (accounts.isEmpty()) {
            if (goal != null) create(month, nextId(month, version), GoalCategory.OTHER, goal, true);
        } else {
            var main = accounts.getFirst();
            if (goal != null) edit(month, main, main.category(), goal);
            // 새 달 계획을 goal: null로 다시 저장해도 이월한 대표 목표는 유지한다.
            else if (month.equals(main.originMonth())) delete(month, main.goalId());
        }
    }

    public void changeMonthlySaving(String month, long delta) {
        if (jdbc.update("""
                UPDATE goal_accounts SET monthly_saving = monthly_saving + ?
                WHERE `month` = ? AND main_slot = 1
                """, delta, month) == 0) {
            throw new ApiException(INVALID_OPTION, "저축 목표가 없어 저축 계획을 바꿀 수 없습니다.", null);
        }
    }

    public void depositSurplus(String month, long id, long amount) {
        if (accounts(month).stream().noneMatch(a -> a.goalId() == id)) {
            throw new ApiException(NOT_FOUND, "해당 월의 저축 목표가 없습니다.", "leftover.goalId");
        }
        var period = Months.parse(month);
        LocalDate today = Months.today();
        LocalDate date = today.isBefore(period.atDay(1)) ? period.atDay(1) :
                today.isAfter(period.atEndOfMonth()) ? period.atEndOfMonth() : today;
        deposit(month, id, "ADJUSTMENT", null, amount, date, null);
    }

    void transferPlanned(String month, long id, long amount, LocalDate date) {
        int updated = jdbc.update("""
                UPDATE goal_accounts SET monthly_saving = monthly_saving - ?
                WHERE `month` = ? AND goal_id = ? AND monthly_saving >= ?
                """, amount, month, id, amount);
        if (updated != 1) throw new ApiException(INVALID_OPTION, null, "fromPlanned");
        deposit(month, id, "PLANNED", null, amount, date, null);
    }

    void deposit(String month, long id, String source, String category, long amount, LocalDate date, String tipId) {
        jdbc.update("""
                INSERT INTO goal_deposits (`month`, goal_id, source, category, amount, deposited_on, tip_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, month, id, source, category, amount, date, tipId);
    }

    List<History> history(String month, long id) {
        var target = require(month, id);
        return jdbc.query("""
                WITH series AS (
                    SELECT `month`, goal_id FROM goal_accounts
                    WHERE goal_id = ? AND COALESCE(origin_month, `month`) = ? AND `month` <= ?
                )
                SELECT source, deposit_id AS id, deposited_on AS day_of_saving, amount, category, tip_id, NULL AS name
                  FROM goal_deposits JOIN series USING (`month`, goal_id)
                UNION ALL
                SELECT 'INCOME', income_id, received_on, amount, category, NULL, name
                  FROM additional_incomes JOIN series USING (`month`, goal_id)
                ORDER BY day_of_saving DESC, id DESC, source
                """, (rs, row) -> new History(rs.getString("source"), rs.getLong("id"),
                rs.getObject("day_of_saving", LocalDate.class), rs.getLong("amount"), rs.getString("category"),
                rs.getString("tip_id"), rs.getString("name")), id, target.originMonth(), month);
    }
}
