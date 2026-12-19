package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.CategoryBalance;
import com.example.demo.budget.MonthlyCalculation.Summary;
import com.example.demo.common.money.MoneyLimits;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static java.lang.Math.addExact;

@Component
public class MonthlyCalculator {

	private final Clock clock;

	public MonthlyCalculator() {
		this(Clock.systemUTC());
	}

	MonthlyCalculator(Clock clock) {
		this.clock = clock.withZone(ZoneId.of("Asia/Seoul"));
	}

	/** 저장된 월 계획을 기준으로 계산한다. 계획이 없는 달에는 A01의 빈 결과를 반환한다. */
	public MonthlyCalculation calculate(MonthSnapshot snapshot) {
		Plan plan = snapshot.plan();
		if (plan == null) {
			return new MonthlyCalculation(null, List.of(), List.of());
		}

		var categories = categoryBalances(snapshot);
		var summary = summarize(snapshot, categories);
		// 모든 초과 항목에는 월 전체 비용을 반영한 동일한 여유 금액을 표시한다.
		var warnings = categories.stream()
				.filter(item -> item.remaining() < 0)
				.map(item -> AdjustmentOptionGenerator.warningFor(item, plan, categories, summary))
				.toList();
		return new MonthlyCalculation(summary, categories, warnings);
	}

	private static List<CategoryBalance> categoryBalances(MonthSnapshot snapshot) {
		var spending = new EnumMap<Category, Long>(Category.class);
		var reserved = new EnumMap<Category, Long>(Category.class);
		Plan plan = snapshot.plan();
		for (var expense : snapshot.expenses()) {
			long spent = spending.getOrDefault(expense.category(), 0L);
			spending.put(expense.category(), MoneyLimits.add(spent, expense.amount(), "amount"));
		}
		for (var event : snapshot.events()) {
			var category = Category.forEvent(event.category());
			if (category == null || !plan.budget().containsKey(category)) continue;
			var totals = event.actualAmount() == null ? reserved : spending;
			var field = event.actualAmount() == null ? "expectedAmount" : "actualAmount";
			totals.put(category, MoneyLimits.add(totals.getOrDefault(category, 0L), event.cost(), field));
		}
		var categories = new ArrayList<CategoryBalance>();
		for (Category category : Category.values()) {
			if (!plan.budget().containsKey(category)) continue;
			long budget = plan.extras().variableBudget(category, plan.budget().get(category));
			long spent = spending.getOrDefault(category, 0L);
			long pending = reserved.getOrDefault(category, 0L);
			categories.add(new CategoryBalance(category, spent, budget - spent - pending, pending));
		}
		return categories;
	}

	private Summary summarize(MonthSnapshot snapshot, List<CategoryBalance> categories) {
		Plan plan = snapshot.plan();
		long budgetTotal = 0;
		long livingCost = 0;
		long actualSpent = 0;
		for (var expense : snapshot.expenses()) {
			actualSpent = MoneyLimits.add(actualSpent, expense.amount(), "amount");
		}
		for (var item : categories) {
			budgetTotal = MoneyLimits.add(budgetTotal, plan.budget().get(item.category()), "budget");
			livingCost = addExact(livingCost, Math.max(item.budget(), item.spent() + item.reserved()));
		}

		long eventCost = 0;
		for (var event : snapshot.events()) {
			String field = event.actualAmount() == null ? "expectedAmount" : "actualAmount";
			eventCost = MoneyLimits.add(eventCost, event.cost(), field);
			if (event.actualAmount() != null) {
				actualSpent = MoneyLimits.add(actualSpent, event.actualAmount(), "actualAmount");
			}
			// 예산에 예약하거나 정산한 금액은 eventCost에서 한 번만 차감한다.
			var category = Category.forEvent(event.category());
			if (category != null && plan.budget().containsKey(category)) livingCost -= event.cost();
		}

		var income = plan.income();
		long incomeTotal = MoneyLimits.add(income.allowance(), income.partTime(), "income");
		incomeTotal = MoneyLimits.add(incomeTotal, income.other(), "income");
		var extras = plan.extras();
		incomeTotal = MoneyLimits.add(incomeTotal, extras.additionalIncome(), "income");
		Goal goal = plan.goal();
		long monthlySaving = goal == null ? 0 : MoneyLimits.check(goal.monthlySaving(), "goal.monthlySaving");
		long planned = MoneyLimits.add(monthlySaving, extras.otherMonthlySaving(), "monthlySaving");
		long saving = MoneyLimits.add(planned, extras.deposited(), "savedAmount");
		long available = incomeTotal - livingCost - extras.fixedCost() - eventCost - saving;
		return new Summary(incomeTotal, budgetTotal, livingCost, eventCost, actualSpent, available,
				goal == null || goal.targetDate() == null ? null : ChronoUnit.DAYS.between(LocalDate.now(clock), goal.targetDate()),
				goal == null ? null : rate(goal, 0),
				goal == null ? null : rate(goal, monthlySaving));
	}

	public static BigDecimal rate(Goal goal, long additionalSaving) {
		return BigDecimal.valueOf(goal.savedAmount())
				.add(BigDecimal.valueOf(additionalSaving))
				.movePointRight(2)
				.divide(BigDecimal.valueOf(goal.targetAmount()), 1, RoundingMode.HALF_UP);
	}
}
