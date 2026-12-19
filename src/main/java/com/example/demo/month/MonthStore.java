package com.example.demo.month;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.function.LongSupplier;

import com.example.demo.finance.Finance.Account;
import com.example.demo.finance.FinanceRepository;
import com.example.demo.finance.GoalRepository;
import com.example.demo.budget.MonthlyCalculator;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.month.Months;
import com.example.demo.month.MonthChange.AddEvent;
import com.example.demo.month.MonthChange.AddEventCut;
import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthChange.ChangeBudget;
import com.example.demo.month.MonthChange.ChangeMonthlySaving;
import com.example.demo.month.MonthChange.DeleteEvent;
import com.example.demo.month.MonthChange.DeleteExpense;
import com.example.demo.month.MonthChange.RestoreEventCut;
import com.example.demo.month.MonthChange.SavePlan;
import com.example.demo.month.MonthChange.SettleEvent;
import com.example.demo.month.MonthChange.UpdateEvent;
import com.example.demo.month.MonthChange.UpdateExpense;

/**
 * 명세서 1절의 공용 함수 loadMonth / saveMonth (A파트 담당).
 * A·B 모든 API는 이 두 함수로만 월별 데이터를 읽고 쓴다.
 */
@Component
public class MonthStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;

    private final GoalRepository goals;
    private final FinanceRepository finance;
    private final MonthlyCalculator calculator;

    public MonthStore(JdbcTemplate jdbc, PlatformTransactionManager txManager,
                      GoalRepository goals, FinanceRepository finance, MonthlyCalculator calculator) {
        this.goals = goals;
        this.finance = finance;
        this.calculator = calculator;
        this.jdbc = jdbc;
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
        this.writeTx = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------ loadMonth

    /**
     * 한 달의 데이터를 같은 시점 기준으로 한 번에 읽는다 (읽기 전용 트랜잭션).
     * 계획이 없으면 version 0, plan null, 빈 목록을 돌려준다.
     * 지출은 날짜·ID 내림차순(A04 순서), 일정은 날짜·ID 오름차순(A08 순서)이다.
     */
    public MonthSnapshot loadMonth(String month) {
        Months.parse(month);
        return readTx.execute(status -> readSnapshot(month));
    }

    private MonthSnapshot readSnapshot(String month) {
        List<long[]> planRows = jdbc.query(
                "SELECT version, allowance, part_time, other_income FROM monthly_plans WHERE `month` = ?",
                (rs, i) -> new long[] {
                        rs.getLong("version"), rs.getLong("allowance"), rs.getLong("part_time"), rs.getLong("other_income")},
                month);
        if (planRows.isEmpty()) {
            return new MonthSnapshot(0, null, List.of(), List.of(), List.of());
        }
        long[] row = planRows.get(0);
        Income income = new Income(row[1], row[2], row[3]);

        var last = new EnumMap<Category, Long>(Category.class);
        var priority = new EnumMap<Category, Priority>(Category.class);
        var budget = new EnumMap<Category, Long>(Category.class);
        jdbc.query("SELECT category, last_amount, priority, budget_amount FROM category_budgets WHERE `month` = ?",
                rs -> {
                    Category category = Category.valueOf(rs.getString("category"));
                    last.put(category, rs.getLong("last_amount"));
                    priority.put(category, Priority.valueOf(rs.getString("priority")));
                    budget.put(category, rs.getLong("budget_amount"));
                },
                month);

        var accounts = goals.accounts(month);

        List<Expense> expenses = jdbc.query(
                "SELECT expense_id, spent_on, category, amount, memo FROM expenses WHERE `month` = ? "
                        + "ORDER BY spent_on DESC, expense_id DESC",
                (rs, i) -> new Expense(rs.getLong("expense_id"), rs.getObject("spent_on", LocalDate.class),
                        Category.valueOf(rs.getString("category")), rs.getLong("amount"), rs.getString("memo")),
                month);

        List<Event> events = jdbc.query(
                """
                SELECT e.event_id, e.title, e.event_date, e.expected_amount, e.actual_amount,
                       d.category, d.start_time, d.google_event_id
                FROM events e LEFT JOIN event_details d USING (`month`, event_id)
                WHERE e.`month` = ? ORDER BY event_date, e.event_id
                """,
                (rs, i) -> new Event(rs.getLong("event_id"), rs.getString("title"),
                        rs.getObject("event_date", LocalDate.class), nullableLong(rs, "expected_amount"),
                        nullableLong(rs, "actual_amount"), rs.getString("category"), rs.getString("start_time"),
                        rs.getString("google_event_id")),
                month);

        List<EventCut> eventCuts = jdbc.query(
                "SELECT event_id, category, cut_amount, restored_amount FROM event_cuts WHERE `month` = ? "
                        + "ORDER BY event_id, category",
                (rs, i) -> new EventCut(rs.getLong("event_id"), Category.valueOf(rs.getString("category")),
                        rs.getLong("cut_amount"), rs.getLong("restored_amount")),
                month);

        Plan plan = new Plan(income, last, priority, budget, accounts.isEmpty() ? null : accounts.getFirst().goal(),
                finance.totals(month, accounts));
        return new MonthSnapshot(row[0], plan, expenses, events, eventCuts);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    // ------------------------------------------------------------------ saveMonth

    /**
     * changes를 한 트랜잭션으로 저장하고 버전을 1 올린다 (명세서 12절).
     * - expectedVersion 0: 첫 계획 저장. changes에 SavePlan이 있어야 한다. 이미 계획이 있으면 409 STALE_VERSION.
     * - expectedVersion 1 이상: DB 버전과 다르면 409 STALE_VERSION, 계획이 없으면 409 PLAN_REQUIRED.
     * - 도중에 하나라도 실패하면 전부 취소(롤백)한다. 버전 증가도 취소된다.
     *   없는 ID는 404 NOT_FOUND, DB 제약 위반 등은 500 SAVE_FAILED.
     */
    public SaveResult saveMonth(String month, long expectedVersion, List<MonthChange> changes) {
        return saveMonth(month, expectedVersion, changes, null);
    }

    /** 확장 원장도 기존 버전 잠금과 동일한 트랜잭션 안에서 갱신한다. */
    public SaveResult saveMonth(String month, long expectedVersion, List<MonthChange> changes, LongSupplier write) {
        Months.parse(month);
        if (expectedVersion < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "X-Plan-Version은 0 이상이어야 합니다.", "X-Plan-Version");
        }
        if (changes == null || (changes.isEmpty() && write == null)) {
            throw new IllegalArgumentException("저장할 변경이 없습니다.");
        }
        try {
            return writeTx.execute(status -> {
                long newVersion = bumpVersion(month, expectedVersion, changes);
                if (expectedVersion != 0) goals.migrate(month);
                var oldGoals = expectedVersion == 0 ? List.<Account>of() : goals.accounts(month);
                Long targetId = null;
                Long createdEventId = null;
                for (MonthChange change : changes) {
                    Long id = apply(month, newVersion, change, createdEventId);
                    if (change instanceof AddEvent) {
                        createdEventId = id;
                    }
                    if (targetId == null && id != null) {
                        targetId = id;
                    }
                }
                if (write != null) targetId = write.getAsLong();
                // 새 수입, 고정비, 모든 목표와 기존 월 계획을 합친 결과가 범위를 벗어나면 전체 롤백.
                goals.propagate(month, oldGoals);
                calculator.calculate(readSnapshot(month));
                return new SaveResult(newVersion, targetId);
            });
        } catch (ApiException e) {
            throw e;
        } catch (DataAccessException e) {
            throw new ApiException(ErrorCode.SAVE_FAILED, null, null);
        }
    }

    /** 버전 검사와 증가. 성공하면 새 버전을 돌려준다. */
    private long bumpVersion(String month, long expectedVersion, List<MonthChange> changes) {
        if (expectedVersion == 0) {
            boolean hasPlan = changes.stream().anyMatch(SavePlan.class::isInstance);
            if (!hasPlan) {
                throw new ApiException(planExists(month) ? ErrorCode.STALE_VERSION : ErrorCode.PLAN_REQUIRED);
            }
            try {
                jdbc.update("INSERT INTO monthly_plans (`month`, version) VALUES (?, 1)", month);
            } catch (DuplicateKeyException e) {
                throw new ApiException(ErrorCode.STALE_VERSION);
            }
            return 1;
        }
        int updated = jdbc.update(
                "UPDATE monthly_plans SET version = version + 1 WHERE `month` = ? AND version = ?",
                month, expectedVersion);
        if (updated == 0) {
            throw new ApiException(planExists(month) ? ErrorCode.STALE_VERSION : ErrorCode.PLAN_REQUIRED);
        }
        return expectedVersion + 1;
    }

    private boolean planExists(String month) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM monthly_plans WHERE `month` = ?", Integer.class, month);
        return count != null && count > 0;
    }

    /** 변경 하나를 반영하고, 대상 지출·일정 ID가 있으면 돌려준다. */
    private Long apply(String month, long version, MonthChange change, Long createdEventId) {
        return switch (change) {
            case SavePlan c -> {
                savePlan(month, version, c.plan());
                yield null;
            }
            case AddExpense c -> {
                ensureExpenseBudget(month, c.category());
                yield insert(
                            "INSERT INTO expenses (`month`, category, spent_on, amount, memo) VALUES (?, ?, ?, ?, ?)",
                            month, c.category().name(), c.date(), c.amount(), memo(c.memo()));
            }
            case UpdateExpense c -> {
                ensureExpenseBudget(month, c.category());
                requireFound(jdbc.update(
                        "UPDATE expenses SET category = ?, spent_on = ?, amount = ?, memo = ? "
                                + "WHERE expense_id = ? AND `month` = ?",
                        c.category().name(), c.date(), c.amount(), memo(c.memo()), c.expenseId(), month));
                yield c.expenseId();
            }
            case DeleteExpense c -> {
                requireFound(jdbc.update("DELETE FROM expenses WHERE expense_id = ? AND `month` = ?",
                        c.expenseId(), month));
                yield c.expenseId();
            }
            case AddEvent c -> insert(
                    "INSERT INTO events (`month`, title, event_date, expected_amount) VALUES (?, ?, ?, ?)",
                    month, c.title(), c.date(), c.expectedAmount());
            case UpdateEvent c -> {
                requireFound(jdbc.update(
                        "UPDATE events SET title = ?, event_date = ?, expected_amount = ? "
                                + "WHERE event_id = ? AND `month` = ?",
                        c.title(), c.date(), c.expectedAmount(), c.eventId(), month));
                yield c.eventId();
            }
            case MonthChange.SaveEventMetadata c -> {
                Long id = c.eventId() == null ? createdEventId : c.eventId();
                var meta = c.metadata();
                // 외부 ID의 유일 키 충돌을 다른 일정의 UPDATE로 처리하지 않는다.
                jdbc.update("INSERT INTO event_details (`month`, event_id) VALUES (?, ?) "
                        + "ON DUPLICATE KEY UPDATE event_id = event_details.event_id", month, id);
                try {
                    jdbc.update("""
                            UPDATE event_details SET category = COALESCE(?, category),
                                start_time = IF(?, NULL, COALESCE(?, start_time)),
                                google_event_id = COALESCE(?, google_event_id)
                            WHERE `month` = ? AND event_id = ?
                            """, meta.category() == null ? null : meta.category().name(),
                            meta.clearTime(), meta.startTime(), meta.googleEventId(), month, id);
                } catch (DuplicateKeyException e) {
                    throw new ApiException(ErrorCode.INVALID_OPTION, "이미 등록한 외부 일정입니다.", "googleEventId");
                }
                yield id;
            }
            case DeleteEvent c -> {
                requireFound(jdbc.update("DELETE FROM events WHERE event_id = ? AND `month` = ?", c.eventId(), month));
                yield c.eventId();
            }
            case SettleEvent c -> {
                requireFound(jdbc.update("UPDATE events SET actual_amount = ? WHERE event_id = ? AND `month` = ?",
                        c.actualAmount(), c.eventId(), month));
                yield c.eventId();
            }
            case ChangeBudget c -> {
                int updated = jdbc.update(
                        "UPDATE category_budgets SET budget_amount = budget_amount + ? WHERE `month` = ? AND category = ?",
                        c.delta(), month, c.category().name());
                if (updated == 0) {
                    throw new ApiException(ErrorCode.PLAN_REQUIRED);
                }
                yield null;
            }
            case MonthChange.DepositSurplus c -> {
                goals.depositSurplus(month, c.goalId(), c.amount());
                yield null;
            }
            case ChangeMonthlySaving c -> {
                goals.changeMonthlySaving(month, c.delta());
                yield null;
            }
            case AddEventCut c -> {
                Long eventId = c.eventId() != null ? c.eventId() : createdEventId;
                if (eventId == null) {
                    throw new IllegalArgumentException("AddEventCut의 eventId가 null이면 앞에 AddEvent가 있어야 합니다.");
                }
                jdbc.update("INSERT INTO event_cuts (`month`, event_id, category, cut_amount) VALUES (?, ?, ?, ?) AS n "
                                + "ON DUPLICATE KEY UPDATE cut_amount = event_cuts.cut_amount + n.cut_amount",
                        month, eventId, c.category().name(), c.amount());
                yield null;
            }
            case RestoreEventCut c -> {
                int updated = jdbc.update(
                        "UPDATE event_cuts SET restored_amount = restored_amount + ? "
                                + "WHERE `month` = ? AND event_id = ? AND category = ?",
                        c.amount(), month, c.eventId(), c.category().name());
                if (updated == 0) {
                    throw new ApiException(ErrorCode.INVALID_OPTION, "복구할 절감 내역이 없습니다.", null);
                }
                yield null;
            }
        };
    }

    /** 예전 계획에 없는 신규 분류는 첫 지출부터 0원 예산으로 관리한다. */
    private void ensureExpenseBudget(String month, Category category) {
        if (category == Category.SOCIAL || category == Category.CAFE) {
            jdbc.update("""
                    INSERT INTO category_budgets (`month`, category, last_amount, priority, budget_amount)
                    VALUES (?, ?, 0, 'KEEP', 0) ON DUPLICATE KEY UPDATE category = category_budgets.category
                    """, month, category.name());
        }
    }

    /** 월 계획에서 빠진 선택 항목은 연결된 지출·일정·절감 내역이 없을 때만 제거한다. */
    private void removeOmittedCategories(String month, Plan plan) {
        for (var category : List.of(Category.CAFE, Category.SOCIAL)) {
            if (plan.budget().containsKey(category)) continue;
            String name = category.name();
            if (jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM category_budgets WHERE `month` = ? AND category = ?)
                       AND (EXISTS(SELECT 1 FROM expenses WHERE `month` = ? AND category = ?)
                         OR EXISTS(SELECT 1 FROM event_cuts WHERE `month` = ? AND category = ?)
                         OR EXISTS(SELECT 1 FROM event_details WHERE `month` = ? AND category = ?))
                    """, Boolean.class, month, name, month, name, month, name, month, name)) {
                throw new ApiException(ErrorCode.INVALID_FIELD,
                        "지출이나 일정에 사용한 항목은 계획에 포함해 주세요.", "budget." + name);
            }
            jdbc.update("DELETE FROM category_budgets WHERE `month` = ? AND category = ?", month, name);
        }
    }

    /** A03 계획 저장. 사용 중인 항목은 연결을 유지한 채 갱신한다. */
    private void savePlan(String month, long version, Plan plan) {
        Income income = plan.income();
        jdbc.update("UPDATE monthly_plans SET allowance = ?, part_time = ?, other_income = ? WHERE `month` = ?",
                income.allowance(), income.partTime(), income.other(), month);

        if (version > 1) removeOmittedCategories(month, plan);
        for (Category category : plan.budget().keySet()) {
            jdbc.update("INSERT INTO category_budgets (`month`, category, last_amount, priority, budget_amount) "
                            + "VALUES (?, ?, ?, ?, ?) AS n ON DUPLICATE KEY UPDATE "
                            + "last_amount = n.last_amount, priority = n.priority, budget_amount = n.budget_amount",
                    month, category.name(), plan.last().get(category), plan.priority().get(category).name(),
                    plan.budget().get(category));
        }

        if (version == 1) {
            goals.initialize(month, plan.goal());
            finance.carryFixed(month);
        } else {
            goals.savePrimary(month, version, plan.goal());
        }
    }

    /** INSERT 후 DB가 새로 발급한 ID를 돌려준다. */
    private Long insert(String sql, Object... args) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    private static void requireFound(int updatedRows) {
        if (updatedRows == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    private static String memo(String memo) {
        return memo == null ? "" : memo;
    }
}
