package com.example.demo.budget.plan;

import com.example.demo.budget.Category;
import com.example.demo.common.money.MoneyLimits;
import org.springframework.stereotype.Service;

import java.util.EnumMap;

@Service
public class PlanPreviewService {

	/** 이전 추천 결과나 저장된 계획을 참조하지 않고 요청의 지난달 지출에서 한 번만 조정한다. */
	public PlanPreviewResponse preview(PlanPreviewRequest request) {
		var budget = new EnumMap<Category, Long>(Category.class);
		long lastTotal = 0;
		long budgetTotal = 0;
		for (Category category : request.last().keySet()) {
			long last = request.last().get(category);
			long step = switch (category) {
				case FOOD, SHOPPING, CAFE, SOCIAL -> 20_000L;
				case TRANSIT, SUBSCRIPTION, DAILY, HOBBY -> 10_000L;
			};
			try {
				long amount = switch (request.priority().get(category)) {
					case ESSENTIAL, KEEP -> last;
					case REDUCE -> Math.max(0, last - step);
					case INCREASE -> Math.addExact(last, step);
				};
				budget.put(category, amount);
				lastTotal = Math.addExact(lastTotal, last);
				budgetTotal = Math.addExact(budgetTotal, amount);
				if (lastTotal > MoneyLimits.MAX_WON || budgetTotal > MoneyLimits.MAX_WON) {
					throw new PlanPreviewException("INVALID_AMOUNT", "월별 금액 범위는 최대 1조 원입니다.", "last");
				}
			} catch (ArithmeticException overflow) {
				throw new PlanPreviewException("INVALID_AMOUNT", "계산 가능한 금액 범위를 초과했습니다.", "last");
			}
		}
		return new PlanPreviewResponse(budget, lastTotal, budgetTotal);
	}
}
