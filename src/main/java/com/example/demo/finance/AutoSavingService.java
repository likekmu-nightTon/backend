package com.example.demo.finance;

import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.month.Months;
import com.example.demo.finance.Finance.AutoSaving;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static com.example.demo.common.error.ErrorCode.*;

@Service
public class AutoSavingService {
    private final MonthStore store;
    private final GoalRepository goals;
    private final MonthlyCalculator calculator;
    private final JdbcTemplate jdbc;

    public AutoSavingService(MonthStore store, GoalRepository goals, MonthlyCalculator calculator, JdbcTemplate jdbc) {
        this.store = store;
        this.goals = goals;
        this.calculator = calculator;
        this.jdbc = jdbc;
    }

    AutoSaving setting(String month) {
        return jdbc.query("SELECT * FROM automatic_savings WHERE `month` = ?", (rs, i) -> new AutoSaving(true,
                rs.getLong("goal_id"), rs.getObject("processed_on", LocalDate.class), rs.getLong("amount")), month)
                .stream().findFirst().orElse(new AutoSaving(false, null, null, 0));
    }

    SaveResult configure(String month, long version, JsonNode body) {
        if (!body.path("enabled").isBoolean()) throw new ApiException(INVALID_FIELD, null, "enabled");
        boolean enabled = body.path("enabled").asBoolean();
        Long id = FinanceInput.goalId(body);
        if (enabled && id == null) throw new ApiException(INVALID_FIELD, null, "goalId");
        return store.saveMonth(month, version, List.of(), () -> {
            if (setting(month).processedOn() != null) {
                throw new ApiException(INVALID_OPTION, "이미 처리한 달의 자동 저축 설정은 변경할 수 없습니다.", "enabled");
            }
            if (!enabled) {
                jdbc.update("DELETE FROM automatic_savings WHERE `month` = ?", month);
                return 0L;
            }
            goals.require(month, id);
            jdbc.update("""
                    INSERT INTO automatic_savings (`month`, goal_id) VALUES (?, ?) AS n
                    ON DUPLICATE KEY UPDATE goal_id = n.goal_id
                    """, month, id);
            return id;
        });
    }

    @Transactional
    public SaveResult execute(String month, long version) {
        var period = Months.parse(month);
        var today = Months.today();
        if (!today.isAfter(period.atEndOfMonth())) {
            throw new ApiException(INVALID_DATE, "월이 끝난 후에 처리할 수 있습니다.", "month");
        }
        var snapshot = store.loadMonth(month);
        if (snapshot.plan() == null) throw new ApiException(PLAN_REQUIRED);
        if (snapshot.version() != version) throw new ApiException(STALE_VERSION);
        var current = setting(month);
        if (!current.enabled()) throw new ApiException(INVALID_OPTION, "자동 저축이 꺼져 있습니다.", "enabled");
        if (current.processedOn() != null) return new SaveResult(version, current.goalId());
        long amount = Math.max(0, calculator.calculate(snapshot).summary().available());
        return store.saveMonth(month, version, List.of(), () -> {
            if (amount > 0) goals.deposit(month, current.goalId(), "AUTO", null, amount, period.atEndOfMonth(), null);
            int rows = jdbc.update("""
                    UPDATE automatic_savings SET processed_on = ?, amount = ?
                    WHERE `month` = ? AND processed_on IS NULL
                    """, today, amount, month);
            if (rows != 1) throw new ApiException(STALE_VERSION);
            return current.goalId();
        });
    }

    record Pending(String month, long version) {}

    List<Pending> pending() {
        return jdbc.query("""
                SELECT a.`month`, p.version FROM automatic_savings a JOIN monthly_plans p USING (`month`)
                WHERE a.processed_on IS NULL AND a.`month` < ? ORDER BY a.`month`
                """, (rs, i) -> new Pending(rs.getString("month"), rs.getLong("version")),
                YearMonth.from(Months.today()).toString());
    }
}
