package com.example.demo.finance;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Extras;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.finance.Finance.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FinanceRepository {
    private final JdbcTemplate jdbc;

    public FinanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Extras totals(String month, List<Account> accounts) {
        long income = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM additional_incomes WHERE `month` = ?", Long.class, month);
        long fixed = 0;
        var reserved = new EnumMap<Category, Long>(Category.class);
        for (var item : fixedExpenses(month)) {
            fixed = MoneyLimits.add(fixed, item.monthlyAmount(), "fixedCost");
            if (item.includedInBudget()) {
                var category = item.category() == FixedCategory.TRANSPORT ? Category.TRANSIT : Category.SUBSCRIPTION;
                reserved.merge(category, item.monthlyAmount(), Long::sum);
            }
        }
        long other = 0;
        long deposited = 0;
        for (int i = 0; i < accounts.size(); i++) {
            var account = accounts.get(i);
            if (i > 0) other = MoneyLimits.add(other, account.goal().monthlySaving(), "monthlySaving");
            deposited = MoneyLimits.add(deposited, account.deposited(), "deposited");
        }
        return new Extras(income, fixed, other, deposited, reserved);
    }

    List<Income> incomes(String month) {
        return jdbc.query("""
                SELECT * FROM additional_incomes WHERE `month` = ? ORDER BY received_on DESC, income_id DESC
                """, (rs, i) -> new Income(rs.getLong("income_id"), rs.getObject("received_on", LocalDate.class),
                rs.getString("name"), IncomeCategory.valueOf(rs.getString("category")), rs.getLong("amount"),
                rs.getObject("goal_id", Long.class)), month);
    }

    long saveIncome(String month, Income input) {
        if (input.incomeId() == 0) {
            jdbc.update("""
                    INSERT INTO additional_incomes (`month`, received_on, name, category, amount, goal_id)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, month, input.date(), input.name(), input.category().name(), input.amount(), input.goalId());
            return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        }
        found(jdbc.update("""
                UPDATE additional_incomes SET received_on = ?, name = ?, category = ?, amount = ?, goal_id = ?
                WHERE `month` = ? AND income_id = ?
                """, input.date(), input.name(), input.category().name(), input.amount(), input.goalId(), month, input.incomeId()));
        return input.incomeId();
    }

    long deleteIncome(String month, long id) {
        found(jdbc.update("DELETE FROM additional_incomes WHERE `month` = ? AND income_id = ?", month, id));
        return id;
    }

    /** 최초 저장 이월과 저장 전 미리보기가 같은 달을 고르도록 한 곳에서 정의한다. */
    private static final String CARRY_SOURCE =
            "(SELECT MAX(`month`) FROM monthly_plans WHERE `month` < ?)";

    public void carryFixed(String month) {
        // 그 이전에 마지막으로 확정한 계획에서 복사한다. 중간에 삭제한 고정비는 되살리지 않는다.
        jdbc.update("""
                INSERT INTO fixed_expenses (`month`, name, category, amount, cycle, pay_day, pay_month, included_in_budget)
                SELECT ?, name, category, amount, cycle, pay_day, pay_month, included_in_budget
                FROM fixed_expenses WHERE `month` = """ + CARRY_SOURCE + " ORDER BY fixed_id", month, month);
    }

    /**
     * 계획이 있는 달은 그 달에 저장된 고정비를, 아직 계획이 없는 달은 최초 저장 때 이월될 고정비를 돌려준다.
     * 이월 예정 항목은 아직 행이 없으므로 fixedId가 0이며, 조회만 하고 아무것도 저장하지 않는다.
     */
    List<Fixed> fixedExpenses(String month, boolean planned) {
        return planned ? fixedExpenses(month) : jdbc.query(
                "SELECT * FROM fixed_expenses WHERE `month` = " + CARRY_SOURCE + " ORDER BY fixed_id",
                (rs, i) -> fixed(rs, 0), month);
    }

    List<Fixed> fixedExpenses(String month) {
        return jdbc.query("SELECT * FROM fixed_expenses WHERE `month` = ? ORDER BY fixed_id",
                (rs, i) -> fixed(rs, rs.getLong("fixed_id")), month);
    }

    private static Fixed fixed(java.sql.ResultSet rs, long id) throws java.sql.SQLException {
        return new Fixed(id, rs.getString("name"),
                FixedCategory.valueOf(rs.getString("category")), rs.getLong("amount"),
                Cycle.valueOf(rs.getString("cycle")), rs.getInt("pay_day"),
                rs.getObject("pay_month", Integer.class), rs.getBoolean("included_in_budget"));
    }

    long saveFixed(String month, Fixed input) {
        if (input.fixedId() == 0) {
            jdbc.update("""
                    INSERT INTO fixed_expenses (`month`, name, category, amount, cycle, pay_day, pay_month, included_in_budget)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, month, input.name(), input.category().name(), input.amount(), input.cycle().name(),
                    input.payDay(), input.payMonth(), input.includedInBudget());
            return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        }
        found(jdbc.update("""
                UPDATE fixed_expenses SET name = ?, category = ?, amount = ?, cycle = ?, pay_day = ?, pay_month = ?,
                    included_in_budget = ? WHERE `month` = ? AND fixed_id = ?
                """, input.name(), input.category().name(), input.amount(), input.cycle().name(),
                input.payDay(), input.payMonth(), input.includedInBudget(), month, input.fixedId()));
        return input.fixedId();
    }

    long deleteFixed(String month, long id) {
        found(jdbc.update("DELETE FROM fixed_expenses WHERE `month` = ? AND fixed_id = ?", month, id));
        return id;
    }

    private static void found(int count) {
        if (count == 0) throw new ApiException(ErrorCode.NOT_FOUND);
    }
}
