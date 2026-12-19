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
	record Simulation(EventPreviewResponse preview, boolean settled, Long estimate) {}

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
		Long estimate = previous != null && request.metadata() != null && request.metadata().omittedEstimate()
				? previous.expectedAmount() : request.expectedAmount();
		if (request.action() == UPDATE && settled && !java.util.Objects.equals(previous.expectedAmount(), estimate)) {
			throw new AdjustmentException(SETTLED_EVENT, "정산한 일정의 예상 금액은 변경할 수 없습니다.", "expectedAmount");
		}

		long before = calculator.calculate(snapshot).summary().available();
		var events = new ArrayList<>(snapshot.events());
		if (previous != null) {
			events.remove(previous);
		}
		String kind = previous == null ? null : previous.category();
		if (request.metadata() != null && request.metadata().category() != null) kind = request.metadata().category().name();
		Category target = Category.forEvent(kind);
		if (request.action() != DELETE) {
			events.add(new Event(previous == null ? 0 : previous.eventId(), request.title(), request.date(),
					estimate, settled ? previous.actualAmount() : null, kind, null, null));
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

		boolean unestimated = request.action() != DELETE && !settled && estimate == null;
		var balance = result.categories().stream().filter(c -> c.category() == target).findFirst().orElse(null);
		long amount = settled ? previous.actualAmount() : estimate == null ? 0L : estimate;
		long monthlyShortfall = shortfall;
		long gap = 0;
		EventPreviewResponse.CategoryImpact impact = null;
		if (balance != null && request.action() != DELETE) {
			// 기존에 있던 초과분과 이번 일정이 추가로 초과하는 금액을 구분한다.
			gap = Math.min(amount, Math.max(0, -balance.remaining()));
			impact = new EventPreviewResponse.CategoryImpact(target, balance.remaining() + amount,
					balance.remaining(), gap, monthlyShortfall);
			shortfall = Math.max(monthlyShortfall, gap);
		}
		boolean skip = request.action() == DELETE || settled || unestimated;
		List<Option> options = skip || shortfall == 0 ? List.of()
				: options(snapshot.plan(), result, amount, shortfall, balance == null ? null : target, gap);
		var status = unestimated ? UNESTIMATED : shortfall == 0 ? WITHIN_BUDGET : OVER_BUDGET;
		var preview = new EventPreviewResponse(snapshot.version(), status, before, result.summary().available(),
				shortfall, options, impact);
		return new Simulation(preview, settled, estimate);
	}

	private static List<Option> options(Plan plan, MonthlyCalculation result, long expected, long shortfall,
			Category target, long gap) {
		var options = new ArrayList<Option>();
		long available = result.summary().available();
		var rate = result.summary().projectedRate();
		long after = Math.addExact(available, shortfall);
		if (expected >= shortfall && (target == null || gap >= shortfall)) {
			options.add(new Option("LOWER_EXPECTED", "약속 예산을 " + won(expected - shortfall) + "으로 조정",
					Map.of(), 0, -shortfall, after, rate));
		}
		Map<Category, Long> increase = gap == 0 ? Map.of() : Map.of(target, gap);
		if (gap > 0 && available >= 0) {
			options.add(new Option("USE_AVAILABLE", "여유 금액 " + won(gap) + " 사용",
					increase, 0, 0, available, rate));
		}
		for (var source : result.categories()) {
			Category category = source.category();
			if (category != target && canCut(plan, source, shortfall)) {
				var delta = new java.util.EnumMap<Category, Long>(Category.class);
				delta.putAll(increase);
				delta.put(category, -shortfall);
				options.add(new Option("CUT_" + category.name(), cutLabel(category, shortfall, "카페 방문"),
						delta, 0, 0, after, rate));
			}
		}
		var goal = plan.goal();
		if (goal != null && goal.monthlySaving() >= shortfall) {
			options.add(new Option("REDUCE_SAVING", "이번 달 저축 " + won(shortfall) + " 줄이기",
					increase, -shortfall, 0, after, MonthlyCalculator.rate(goal, goal.monthlySaving() - shortfall)));
		}
		return options;
	}
}
