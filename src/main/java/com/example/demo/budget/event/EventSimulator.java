package com.example.demo.budget.event;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.AdjustmentOptionGenerator.*;
import static com.example.demo.budget.event.EventPreviewRequest.Action.*;
import static com.example.demo.budget.event.EventPreviewResponse.Status.*;
import static com.example.demo.budget.web.AdjustmentException.Code.*;

@Component
class EventSimulator {

	private final MonthlyCalculator calculator;

	EventSimulator(MonthlyCalculator calculator) {
		this.calculator = calculator;
	}

	EventPreviewResponse simulate(MonthSnapshot snapshot, EventPreviewRequest request) {
		return evaluate(snapshot, request).preview();
	}

	/** 정산 여부는 저장 시 사용하고 미리보기 응답에는 노출하지 않는다. */
	record Simulation(EventPreviewResponse preview, boolean settled) {}

	Simulation evaluate(MonthSnapshot snapshot, EventPreviewRequest request) {
		Event previous = request.action() == CREATE ? null : snapshot.events().stream()
				.filter(event -> event.eventId() == request.eventId())
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId"));
		String external = request.metadata() == null ? null : request.metadata().googleEventId();
		if (external != null && (snapshot.events().stream().anyMatch(event ->
				event != previous && external.equals(event.googleEventId())) ||
				(previous != null && previous.googleEventId() != null && !external.equals(previous.googleEventId())))) {
			throw new AdjustmentException(INVALID_OPTION, "외부 일정 연결을 확인해 주세요.", "googleEventId");
		}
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

		// 정산된 일정의 제목·날짜 수정으로 기존 적자를 새로 배분하지 않는다.
		List<Option> options = shortfall == 0 || request.action() == DELETE || settled ? List.of()
				: options(snapshot.plan(), result, request.expectedAmount(), shortfall);
		var preview = new EventPreviewResponse(snapshot.version(), shortfall == 0 ? WITHIN_BUDGET : OVER_BUDGET,
				before, result.summary().available(), shortfall, options);
		return new Simulation(preview, settled);
	}

	private static List<Option> options(Plan plan, MonthlyCalculation result, long expected, long shortfall) {
		var options = new ArrayList<Option>();
		var rate = result.summary().projectedRate();
		// 각각 단독으로 부족액을 전액 충당할 수 있는 안만 반환한다.
		long after = Math.addExact(result.summary().available(), shortfall);
		if (expected >= shortfall) {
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
