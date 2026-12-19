package com.example.demo.finance;

import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.finance.Finance.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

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
                       COALESCE((SELECT SUM(amount) FROM additional_incomes i
                           WHERE i.`month` = g.`month` AND i.goal_id = g.goal_id), 0) +
                       COALESCE((SELECT SUM(amount) FROM goal_deposits d
                           WHERE d.`month` = g.`month` AND d.goal_id = g.goal_id), 0) AS deposited
                  FROM goal_accounts g WHERE g.`month` = ?
                UNION ALL
                SELECT 1, 1, 'OTHER', name, target_date, target_amount, saved_amount, monthly_saving, 0
                  FROM savings_goals WHERE `month` = ?
                ORDER BY main_slot DESC, goal_id
                """, (rs, row) -> {
            long deposited = rs.getLong("deposited");
            var goal = new Goal(rs.getString("name"), rs.getObject("target_date", LocalDate.class),
                    rs.getLong("target_amount"), MoneyLimits.add(rs.getLong("opening_saved"), deposited, "savedAmount"),
                    rs.getLong("monthly_saving"));
            return new Account(rs.getLong("goal_id"), GoalCategory.valueOf(rs.getString("category")), goal, deposited);
        }, month, month);
    }

    Account require(String month, long id) {
        return accounts(month).stream().filter(a -> a.goalId() == id).findFirst()
                .orElseThrow(() -> new ApiException(NOT_FOUND, "해당 월에 목표가 없습니다.", "goalId"));
    }

    // 목표 ID는 해당 월의 생성 버전이다. 삭제 후에도 이전 식별자를 재사용하지 않는다.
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
            if (goal != null) create(month, version, GoalCategory.OTHER, goal, true);
        } else {
            var main = accounts.getFirst();
            if (goal != null) edit(month, main, main.category(), goal);
            else delete(month, main.goalId());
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
        require(month, id);
        return jdbc.query("""
                SELECT source, deposit_id AS id, deposited_on AS day_of_saving, amount, category, tip_id, NULL AS name
                  FROM goal_deposits WHERE `month` = ? AND goal_id = ?
                UNION ALL
                SELECT 'INCOME', income_id, received_on, amount, category, NULL, name
                  FROM additional_incomes WHERE `month` = ? AND goal_id = ?
                ORDER BY day_of_saving DESC, id DESC, source
                """, (rs, row) -> new History(rs.getString("source"), rs.getLong("id"),
                rs.getObject("day_of_saving", LocalDate.class), rs.getLong("amount"), rs.getString("category"),
                rs.getString("tip_id"), rs.getString("name")), month, id, month, id);
    }
}
