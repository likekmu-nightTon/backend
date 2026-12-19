package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.budget.MonthlyCalculation.CategoryBalance;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculation.Summary;
import com.example.demo.budget.MonthlyCalculation.Warning;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AdjustmentOptionGenerator {

	private AdjustmentOptionGenerator() {}

	static Warning warningFor(CategoryBalance target, Plan plan, List<CategoryBalance> categories, Summary summary) {
		long excess = Math.negateExact(target.remaining());
		var options = new ArrayList<Option>();
		long increase = targetIncrease(plan, target.category(), excess);
		for (var source : categories) {
			Category category = source.category();
			if (category == target.category() || !canCut(plan, source, excess)) {
				continue;
			}
			// 초과분은 이미 생활비에 포함됐다. 다른 항목에서 옮기면 그만큼 여유 금액이 회복된다.
			options.add(new Option("CUT_" + category.name(), cutLabel(category, excess, "커피"),
					Map.of(category, -excess, target.category(), increase), 0, 0,
					Math.addExact(summary.available(), excess), summary.projectedRate()));
		}

		// 초과분을 반영한 잔액이 0원이면 정확히 충당한 경우다. 여기서 한 번 더 빼지 않는다.
		if (summary.available() >= 0) {
			options.add(new Option("USE_AVAILABLE", "여유 금액 " + won(excess) + " 사용",
					Map.of(target.category(), increase), 0, 0, summary.available(), summary.projectedRate()));
		}
		return new Warning(target.category(), target.budget(), target.spent(),
				excess, summary.available(), options);
	}

	public static long targetIncrease(Plan plan, Category category, long excess) {
		long fixed = plan.extras().includedFixed().getOrDefault(category, 0L);
		return Math.max(0, fixed - plan.budget().get(category)) + excess;
	}

	public static boolean canCut(Plan plan, CategoryBalance source, long amount) {
		return plan.priority().get(source.category()) == Priority.REDUCE && source.remaining() >= amount;
	}

	public static String cutLabel(Category category, long amount, String cafeLabel) {
		if (category == Category.FOOD && amount % 10_000 == 0) {
			return "배달 " + amount / 10_000 + "회 줄이기";
		}
		if (category == Category.CAFE && amount % 5_000 == 0) {
			return cafeLabel + " " + amount / 5_000 + "회 줄이기";
		}
		return categoryName(category) + " 예산 " + won(amount) + " 줄이기";
	}

	public static String categoryName(Category category) {
		return switch (category) {
			case FOOD -> "식비";
			case TRANSIT -> "교통비";
			case SUBSCRIPTION -> "구독비";
			case SHOPPING -> "쇼핑";
			case CAFE -> "카페";
			case SOCIAL -> "약속·행사";
			case DAILY -> "생필품";
			case HOBBY -> "취미";
		};
	}

	public static String won(long amount) {
		if (amount == 0) {
			return "0원";
		}
		return amount % 10_000 == 0
				? String.format(Locale.KOREA, "%,d만 원", amount / 10_000)
				: String.format(Locale.KOREA, "%,d원", amount);
	}
}
