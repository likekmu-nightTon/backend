package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.Option;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.AdjustmentException.Code.*;
import static com.example.demo.budget.AdjustmentOptionGenerator.*;
import static com.example.demo.budget.EventPreviewRequest.Action.*;
import static com.example.demo.budget.EventPreviewResponse.Status.*;

@Component
class EventSimulator {

	private final MonthlyCalculator calculator;

	EventSimulator(MonthlyCalculator calculator) {
		this.calculator = calculator;
	}

	/** 확정 시에도 같은 월 데이터로 다시 검증할 수 있도록 저장소에 접근하지 않는다. */
	EventPreviewResponse simulate(MonthSnapshot snapshot, EventPreviewRequest request) {
		Event previous = request.action() == CREATE ? null : snapshot.events().stream()
				.filter(event -> event.eventId() == request.eventId())
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId"));
		boolean settled = previous != null && previous.actualAmount() != null;
		if (request.action() == UPDATE && settled && previous.expectedAmount() != request.expectedAmount()) {
			throw new AdjustmentException(SETTLED_EVENT, "정산한 일정의 예상 금액은 변경할 수 없습니다.", "expectedAmount");
		}

		long before = calculator.calculate(snapshot).summary().available();
		var events = new ArrayList<>(snapshot.events());
		if (previous != null) {
			events.remove(previous);
		}
		if (request.action() != DELETE) {
			// 새 일정의 임시 ID는 저장하거나 응답에 노출하지 않는다.
			events.add(new Event(previous == null ? 0 : previous.eventId(), request.title(), request.date(),
					request.expectedAmount(), settled ? previous.actualAmount() : null));
		}
		var changed = new MonthSnapshot(snapshot.version(), snapshot.plan(), snapshot.expenses(), events, snapshot.eventCuts());
		MonthlyCalculation result;
		long shortfall;
		try {
			result = calculator.calculate(changed);
			shortfall = Math.negateExact(Math.min(0, result.summary().available()));
		} catch (ArithmeticException overflow) {
			throw new AdjustmentException(INVALID_AMOUNT, "월별 계산이 가능한 금액을 초과했습니다.", "expectedAmount");
		}

		List<Option> options = shortfall == 0 || request.action() == DELETE ? List.of()
				: options(snapshot.plan(), result, request.expectedAmount(), settled, shortfall);
		return new EventPreviewResponse(snapshot.version(), shortfall == 0 ? WITHIN_BUDGET : OVER_BUDGET,
				before, result.summary().available(), shortfall, options);
	}

	private static List<Option> options(Plan plan, MonthlyCalculation result, long expected, boolean settled, long shortfall) {
		var options = new ArrayList<Option>();
		var rate = result.summary().projectedRate();
		// 각각 단독으로 부족액을 전액 충당할 수 있는 안만 반환한다.
		long after = Math.addExact(result.summary().available(), shortfall);
		if (!settled && expected >= shortfall) {
			options.add(new Option("LOWER_EXPECTED", "약속 예산을 " + won(expected - shortfall) + "으로 조정",
					Map.of(), 0, -shortfall, after, rate));
		}
		for (var source : result.categories()) {
			if (canCut(plan, source, shortfall)) {
				Category category = source.category();
				options.add(new Option("CUT_" + category.name(), cutLabel(category, shortfall, "카페 방문"),
						Map.of(category, -shortfall), 0, 0, after, rate));
			}
		}
		var goal = plan.goal();
		if (goal != null && goal.monthlySaving() >= shortfall) {
			options.add(new Option("REDUCE_SAVING", "이번 달 저축 " + won(shortfall) + " 줄이기",
					Map.of(), -shortfall, 0, after, MonthlyCalculator.rate(goal, goal.monthlySaving() - shortfall)));
		}
		return options;
	}
}
