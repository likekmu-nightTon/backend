package com.example.demo.budget.settlement;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.settlement.SettlementPreviewResponse.Status.*;
import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_AMOUNT;
import static com.example.demo.budget.web.AdjustmentException.Code.NOT_FOUND;

@Component
class SettlementSimulator {

	private final MonthlyCalculator calculator;

	SettlementSimulator(MonthlyCalculator calculator) {
		this.calculator = calculator;
	}

	/** 확정 시에도 동일한 계산으로 선택지를 재검증할 수 있도록 원본과 저장소를 변경하지 않는다. */
	SettlementPreviewResponse simulate(MonthSnapshot snapshot, long eventId, long actualAmount) {
		var event = snapshot.events().stream()
				.filter(item -> item.eventId() == eventId)
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId"));

		// 상태는 최초 예상액과 비교하고, 이번에 풀리는 돈은 직전 반영액으로 계산한다.
		Long difference = event.expectedAmount() == null ? null : event.expectedAmount() - actualAmount;
		var status = difference == null ? UNESTIMATED : difference > 0 ? UNDER : difference == 0 ? EXACT : OVER;
		long released = event.cost() - actualAmount;

		var events = new ArrayList<>(snapshot.events());
		events.set(events.indexOf(event), new Event(eventId, event.title(), event.date(), event.expectedAmount(), actualAmount,
				event.category(), event.startTime(), event.googleEventId()));
		var changed = new MonthSnapshot(snapshot.version(), snapshot.plan(), snapshot.expenses(), events, snapshot.eventCuts());
		try {
			var result = calculator.calculate(changed);
			long available = result.summary().available();
			var category = Category.forEvent(event.category());
			var bucket = result.categories().stream().filter(c -> c.category() == category).findFirst().orElse(null);
			// 카테고리 안에서 남은 돈과 월 전체에서 실제로 풀린 금액을 분리한다.
			long releasedCash = released;
			if (bucket != null) {
				releasedCash = Math.max(0, released - bucket.remaining()) - Math.max(0, -bucket.remaining());
			}
			Long before = previousAvailable(available, releasedCash);
			long gap = bucket == null ? 0 : Math.min(Math.max(0, -bucket.remaining()), Math.max(0, -released));
			long shortfall = Math.max(gap, Math.max(0, -available));
			long fromBudget = Math.max(0, released - releasedCash);
			long distributable = difference == null ? 0 : Math.max(0,
					Math.min(difference, Math.min(released, available + fromBudget)));
			boolean canSuggestCuts = released < 0 || (released > 0 && status == OVER);
			var options = SettlementOptionGenerator.options(snapshot, eventId, result, distributable,
					canSuggestCuts ? shortfall : 0);
			if (bucket != null) {
				options = categoryOptions(options, category, gap, available, Math.min(distributable, fromBudget));
			}
			return new SettlementPreviewResponse(snapshot.version(), eventId, status, event.expectedAmount(),
					actualAmount, difference, before, available, shortfall, options);
		} catch (ApiException e) {
			// 미정산 일정의 예상액을 더할 때 한도를 넘어도 정산 화면에서 수정할 필드는 actualAmount다.
			if (e.errorCode() == ErrorCode.INVALID_AMOUNT && "expectedAmount".equals(e.field())) {
				throw new ApiException(ErrorCode.INVALID_AMOUNT, e.getMessage(), "actualAmount");
			}
			throw e;
		} catch (ArithmeticException overflow) {
			throw new AdjustmentException(INVALID_AMOUNT, "월별 계산이 가능한 금액을 초과했습니다.", "actualAmount");
		}
	}

	private static List<Option> categoryOptions(List<Option> options, Category category,
			long gap, long available, long fromBudget) {
		var adjusted = new ArrayList<Option>();
		for (var option : options) {
			if (option.code().equals("NONE")) {
				if (gap > 0 && available >= 0) {
					adjusted.add(new Option("USE_AVAILABLE", "여유 금액으로 초과분 충당",
							Map.of(category, gap), 0, 0, available, option.projectedRateAfter()));
				}
				adjusted.add(option);
				continue;
			}
			var delta = new EnumMap<Category, Long>(Category.class);
			delta.putAll(option.budgetDelta());
			long after = option.availableAfter();
			if (gap > 0) {
				delta.put(category, gap);
				after = available + option.totalCutAmount();
			} else if (fromBudget > 0) {
				if (delta.containsKey(category)) continue;
				long moved = Math.min(fromBudget, option.savingDelta() + delta.values().stream().mapToLong(Long::longValue).sum());
				delta.put(category, -moved);
				after += moved;
			}
			adjusted.add(new Option(option.code(), option.label(), delta, option.savingDelta(),
					option.expectedDelta(), after, option.projectedRateAfter()));
		}
		return List.copyOf(adjusted);
	}

	private static Long previousAvailable(long available, long released) {
		try {
			return Math.subtractExact(available, released);
		} catch (ArithmeticException invalidHistory) {
			// 이전 잔액 자체가 long 범위 밖이어도 정상 금액으로의 정정은 허용한다.
			return null;
		}
	}
}
