package com.example.demo.budget.settlement;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.budget.MonthlyCalculation;
import com.example.demo.budget.MonthlyCalculation.CategoryBalance;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculation.Summary;
import com.example.demo.budget.MonthlyCalculator;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.AdjustmentOptionGenerator.*;
import static com.example.demo.budget.Category.CAFE;
import static com.example.demo.budget.Category.FOOD;

final class SettlementOptionGenerator {

	private SettlementOptionGenerator() {}

	static List<Option> options(MonthSnapshot snapshot, long eventId, MonthlyCalculation result,
			long distributable, long newShortfall) {
		var choices = new ArrayList<Option>();
		var summary = result.summary();
		if (distributable > 0) {
			addSurplusOptions(choices, snapshot, eventId, result, distributable);
		} else if (newShortfall > 0) {
			addCutOptions(choices, snapshot.plan(), result, newShortfall);
		}

		String label = summary.available() < 0 ? "지출만 기록하고 부족액 유지" : "여유 금액으로 유지";
		choices.add(new Option("NONE", label, Map.of(), 0, 0, summary.available(), summary.projectedRate()));
		return choices;
	}

	private static void addSurplusOptions(List<Option> choices, MonthSnapshot snapshot, long eventId,
			MonthlyCalculation result, long amount) {
		var plan = snapshot.plan();
		var goal = plan.goal();
		var summary = result.summary();
		if (goal != null) {
			long saving = Math.addExact(goal.monthlySaving(), amount);
			choices.add(new Option("ADD_SAVING", goal.name() + " 저축에 " + won(amount) + " 추가",
					Map.of(), amount, 0, summary.available() - amount, MonthlyCalculator.rate(goal, saving)));
		}
		for (var item : result.categories()) {
			if (plan.priority().get(item.category()) == Priority.INCREASE) {
				choices.add(increase(item, amount, summary, false));
			}
		}

		var limits = new EnumMap<Category, Long>(Category.class);
		for (var cut : snapshot.eventCuts()) {
			if (cut.eventId() == eventId) {
				limits.put(cut.category(), cut.cutAmount() - cut.restoredAmount());
			}
		}
		for (var item : result.categories()) {
			long restore = Math.min(amount, limits.getOrDefault(item.category(), 0L));
			if (restore > 0) {
				choices.add(increase(item, restore, summary, true));
			}
		}
	}

	private static Option increase(CategoryBalance item, long amount, Summary summary, boolean restore) {
		var category = item.category();
		String code = (restore ? "RESTORE_" : "INCREASE_") + category.name();
		String label = categoryName(category) + " 예산 " + won(amount) + (restore ? " 복구" : " 늘리기");
		// 이미 생활비에 포함된 초과 지출과 겹치는 부분은 여유 금액에서 다시 차감하지 않는다.
		long extraCost = Math.max(0, amount + Math.min(0, item.remaining()));
		return new Option(code, label, Map.of(category, amount), 0, 0,
				summary.available() - extraCost, summary.projectedRate());
	}

	private static void addCutOptions(List<Option> choices, Plan plan, MonthlyCalculation result, long shortfall) {
		var summary = result.summary();
		var remaining = new EnumMap<Category, Long>(Category.class);
		for (var item : result.categories()) {
			if (canCut(plan, item, 1)) {
				remaining.put(item.category(), item.remaining());
			}
		}

		// 두 항목을 한 번 이상 줄여 정확히 메울 수 있다면 카페와 배달의 횟수를 비슷하게 맞춘다.
		long minFood = Math.max(1, shortfall - remaining.getOrDefault(CAFE, 0L));
		long maxFood = Math.min(shortfall - 1, remaining.getOrDefault(FOOD, 0L));
		long minOrders = Math.ceilDiv(minFood, 10_000L);
		long maxOrders = maxFood / 10_000;
		if (shortfall % 5_000 == 0 && minOrders <= maxOrders) {
			long orders = Math.clamp(shortfall / 15_000, minOrders, maxOrders);
			long food = orders * 10_000;
			long cafe = shortfall - food;
			String label = "카페 " + cafe / 5_000 + "회와 배달 " + orders + "회 줄이기";
			choices.add(new Option("CUT_CAFE_FOOD", label, Map.of(CAFE, -cafe, FOOD, -food),
					0, 0, 0, summary.projectedRate()));
			return;
		}
		for (var item : result.categories()) {
			if (canCut(plan, item, shortfall)) {
				var category = item.category();
				choices.add(new Option("CUT_" + category.name(), cutLabel(category, shortfall, "카페 방문"),
						Map.of(category, -shortfall), 0, 0, 0, summary.projectedRate()));
			}
		}
		if (choices.isEmpty() && minFood <= maxFood) {
			// 한 항목만으로 부족하고 횟수로도 맞지 않으면 실제 줄일 금액을 표시한다.
			long food = Math.clamp(shortfall - shortfall / 3, minFood, maxFood);
			long cafe = shortfall - food;
			String label = "카페 " + won(cafe) + ", 식비 " + won(food) + " 줄이기";
			choices.add(new Option("CUT_CAFE_FOOD", label, Map.of(CAFE, -cafe, FOOD, -food),
					0, 0, 0, summary.projectedRate()));
		}
	}
}
