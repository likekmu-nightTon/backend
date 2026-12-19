package com.example.demo.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Extras;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.common.month.Months;
import org.jspecify.annotations.Nullable;

public final class Finance {
    private Finance() {}

    public enum GoalCategory { TRAVEL, ELECTRONICS, EMERGENCY, EDUCATION, SHOPPING, OTHER }
    public enum IncomeCategory { PART_TIME, ALLOWANCE, SECONDHAND, SCHOLARSHIP, CASHBACK, OTHER }
    public enum FixedCategory { TELECOM, SUBSCRIPTION, TRANSPORT, HOUSING, INSURANCE, SCHOOL, ETC }
    public enum Cycle { WEEKLY, MONTHLY, YEARLY }

    public record Income(long incomeId, LocalDate date, String name, IncomeCategory category, long amount,
                         @Nullable Long goalId) {}

    public record Fixed(long fixedId, String name, FixedCategory category, long amount, Cycle cycle,
                        int payDay, @Nullable Integer payMonth, boolean includedInBudget) {
        @com.fasterxml.jackson.annotation.JsonProperty
        public long monthlyAmount() {
            return switch (cycle) {
                case WEEKLY -> MoneyLimits.check(amount * 4, "amount");
                case MONTHLY -> amount;
                case YEARLY -> amount / 12;
            };
        }
    }

    public record Account(long goalId, GoalCategory category, Goal goal, long deposited, String originMonth) {
        public GoalView view(boolean main) {
            LocalDate date = goal.targetDate();
            LocalDate today = Months.today();
            long remaining = Math.max(0, goal.targetAmount() - goal.savedAmount());
            long months = date == null ? 1 : Math.max(1, ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(date)) + 1);
            return new GoalView(goalId, originMonth, main, category, goal.name(), date, goal.targetAmount(), goal.savedAmount(),
                    goal.monthlySaving(), deposited, date == null ? null : ChronoUnit.DAYS.between(today, date),
                    remaining, date == null ? null : (remaining + months - 1) / months,
                    MonthlyCalculator.rate(goal, 0), MonthlyCalculator.rate(goal, goal.monthlySaving()));
        }
    }

    public record GoalView(long goalId, String originMonth, boolean primary, GoalCategory category, String name,
                           @Nullable LocalDate targetDate, long targetAmount, long savedAmount, long monthlySaving,
                           long deposited, @Nullable Long daysLeft, long remainingAmount, @Nullable Long requiredMonthlySaving,
                           BigDecimal currentRate, BigDecimal projectedRate) {}

    public record History(String source, long id, LocalDate date, long amount, @Nullable String category,
                          @Nullable String tipId, @Nullable String name) {}
    public record AutoSaving(boolean enabled, @Nullable Long goalId, @Nullable LocalDate processedOn, long amount) {}
    public record Tip(String tipId, Category category, String title, long amount, long maxAmount) {}
    public record Items<T>(long version, List<T> items) {}
    public record Detail<T>(long version, T item) {}
    public record Dashboard(long version, @Nullable Extras totals, List<GoalView> goals, List<Income> incomes,
                            List<Fixed> fixedExpenses, AutoSaving autoSaving, List<Tip> tips) {}
}
