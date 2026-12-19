package com.example.demo.budget.event;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.Category.*;
import static com.example.demo.budget.event.EventPreviewRequest.Action.*;
import static com.example.demo.budget.event.EventPreviewResponse.Status.*;
import static org.assertj.core.api.Assertions.assertThat;

class EventSimulatorTest {

	private static final LocalDate DATE = LocalDate.of(2026, 12, 24);
	private final MonthlyCalculator calculator = new MonthlyCalculator();
	private final EventSimulator simulator = new EventSimulator(calculator);
	private MonthSnapshot snapshot;

	@BeforeEach
	void loadSnapshot() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			snapshot = JsonMapper.builder().build().readValue(input, MonthSnapshot.class);
		}
	}

	private static EventPreviewRequest create(long amount) {
		return new EventPreviewRequest(CREATE, null, "약속", DATE, amount);
	}

	private static EventPreviewRequest update(long amount) {
		return new EventPreviewRequest(UPDATE, 41L, "저녁", DATE.plusDays(1), amount);
	}

	private static EventPreviewRequest delete() {
		return new EventPreviewRequest(DELETE, 41L, null, null, null);
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 99_999, 100_000})
	void withinBudgetIncludesExactBoundary(long expected) {
		assertThat(simulator.simulate(snapshot, create(expected))).isEqualTo(
				new EventPreviewResponse(1, WITHIN_BUDGET, 100_000, 100_000 - expected, 0, List.of()));
	}

	@Test
	void comparesFullOptionsAndLeavesTheOriginalPlanIntact() {
		var before = calculator.calculate(snapshot);
		var result = simulator.simulate(snapshot, create(120_000));
		assertThat(result.version()).isEqualTo(1);
		assertThat(result.status()).isEqualTo(OVER_BUDGET);
		assertThat(result.availableBefore()).isEqualTo(100_000);
		assertThat(result.availableBeforeAdjustment()).isEqualTo(-20_000);
		assertThat(result.shortfall()).isEqualTo(20_000);
		var rate = new BigDecimal("60.0");
		assertThat(result.options()).contains(
				new Option("LOWER_EXPECTED", "약속 예산을 10만 원으로 조정", Map.of(), 0, -20_000, 0, rate),
				new Option("CUT_CAFE", "카페 방문 4회 줄이기", Map.of(CAFE, -20_000L), 0, 0, 0, rate),
				new Option("CUT_SHOPPING", "쇼핑 예산 2만 원 줄이기", Map.of(SHOPPING, -20_000L), 0, 0, 0, rate),
				new Option("REDUCE_SAVING", "이번 달 저축 2만 원 줄이기", Map.of(), -20_000, 0, 0, new BigDecimal("56.0")));
		assertThat(result.options()).allSatisfy(option -> {
			long delta = option.budgetDelta().values().stream().mapToLong(Long::longValue).sum()
					+ option.savingDelta() + option.expectedDelta();
			assertThat(delta).isEqualTo(-20_000);
			assertThat(option.availableAfter()).isZero();
		});
		assertThat(simulator.simulate(snapshot, create(120_000))).isEqualTo(result);
		assertThat(snapshot.events()).isEmpty();
		assertThat(calculator.calculate(snapshot)).isEqualTo(before);
	}

	@Test
	void allowsOnlyUnspentReduceBudgetsThatCoverTheEntireShortfall() {
		var expenses = List.of(new Expense(1, DATE, CAFE, 40_001, null),
				new Expense(2, DATE, SHOPPING, 60_000, null));
		var spent = new MonthSnapshot(3, snapshot.plan(), expenses, List.of(), List.of());
		assertThat(simulator.simulate(spent, create(120_000)).options()).extracting(Option::code)
				.containsExactlyInAnyOrder("LOWER_EXPECTED", "CUT_FOOD", "CUT_SUBSCRIPTION", "CUT_SHOPPING", "REDUCE_SAVING");
	}

	@Test
	void noGoalMeansNoSavingOptionAndNoProjectedRate() {
		var plan = snapshot.plan();
		var noGoal = new Plan(plan.income(), plan.last(), plan.priority(), plan.budget(), null);
		var month = new MonthSnapshot(1, noGoal, List.of(), List.of(), List.of());
		var result = simulator.simulate(month, create(220_000));
		assertThat(result.shortfall()).isEqualTo(20_000);
		assertThat(result.options()).extracting(Option::code).contains("LOWER_EXPECTED").doesNotContain("REDUCE_SAVING");
		assertThat(result.options()).allMatch(option -> option.projectedRateAfter() == null);
	}

	@Test
	void existingDeficitCanLeaveNoViableOption() {
		var other = new Event(20, "여행", DATE, 350_000, null);
		var month = new MonthSnapshot(2, snapshot.plan(), List.of(), List.of(other), List.of());
		assertThat(simulator.simulate(month, create(1))).isEqualTo(
				new EventPreviewResponse(2, OVER_BUDGET, -250_000, -250_001, 250_001, List.of()));
	}

	@Test
	void replacesTheOldCostAndKeepsPriorCutsWhenDeleting() {
		var event = new Event(41, "약속", DATE, 80_000, null);
		var cut = new EventCut(41, CAFE, 20_000, 0);
		var month = new MonthSnapshot(2, snapshot.plan(), List.of(), List.of(event), List.of(cut));
		assertThat(simulator.simulate(month, update(100_000))).isEqualTo(
				new EventPreviewResponse(2, WITHIN_BUDGET, 20_000, 0, 0, List.of()));
		assertThat(simulator.simulate(month, update(120_000)).shortfall()).isEqualTo(20_000);
		assertThat(simulator.simulate(month, delete())).isEqualTo(
				new EventPreviewResponse(2, WITHIN_BUDGET, 20_000, 100_000, 0, List.of()));
		assertThat(month.events()).containsExactly(event);
		assertThat(month.eventCuts()).containsExactly(cut);
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 40_000, 120_000})
	void settledEventsKeepActualCostUntilDeleted(long actual) {
		var event = new Event(41, "정산 완료", DATE, 80_000, actual);
		var month = new MonthSnapshot(3, snapshot.plan(), List.of(), List.of(event), List.of());
		var edited = simulator.simulate(month, update(80_000));
		assertThat(edited.availableBefore()).isEqualTo(100_000 - actual);
		assertThat(edited.availableBeforeAdjustment()).isEqualTo(edited.availableBefore());
		assertThat(edited.options()).isEmpty();
		assertThat(simulator.simulate(month, delete()).availableBeforeAdjustment()).isEqualTo(100_000);
	}

	@Test
	void neverProposesOptionsOnDeleteEvenIfStillOverBudget() {
		var events = List.of(new Event(41, "약속", DATE, 10_000, 5_000L), new Event(42, "여행", DATE, 120_000, null));
		var month = new MonthSnapshot(4, snapshot.plan(), List.of(), events, List.of());
		assertThat(simulator.simulate(month, delete())).isEqualTo(
				new EventPreviewResponse(4, OVER_BUDGET, -25_000, -20_000, 20_000, List.of()));
	}
}
