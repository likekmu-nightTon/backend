package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.*;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.Category.*;
import static com.example.demo.budget.settlement.SettlementPreviewResponse.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SettlementSimulatorTest {

	private static final LocalDate DATE = LocalDate.of(2026, 12, 24);
	private static final EventCut CUT = new EventCut(41, CAFE, 20_000, 0);
	private static final BigDecimal RATE = new BigDecimal("60.0");
	private final MonthlyCalculator calculator = new MonthlyCalculator();
	private final SettlementSimulator simulator = new SettlementSimulator(calculator);
	private Plan plan;

	@BeforeEach
	void loadPlanAfterCafeCut() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var base = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
			var budget = new EnumMap<>(base.budget());
			budget.put(CAFE, 40_000L);
			plan = new Plan(base.income(), base.last(), base.priority(), budget, base.goal());
		}
	}

	private MonthSnapshot month(Long previous) {
		var event = new Event(41, "약속", DATE, 120_000, previous);
		return new MonthSnapshot(2, plan, List.of(), List.of(event), List.of(CUT));
	}

	private static Option option(SettlementPreviewResponse preview, String code) {
		return preview.options().stream().filter(o -> o.code().equals(code)).findFirst().orElseThrow();
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void eventTotalOverflowPointsToActualAmountRegardlessOfOrder(boolean targetFirst) {
		var target = new Event(41, "정산 대상", DATE, 10_000, null);
		var other = new Event(42, "미정산", DATE, 1, null);
		var events = targetFirst ? List.of(target, other) : List.of(other, target);
		var snapshot = new MonthSnapshot(3, plan, List.of(), events, List.of());

		assertThatThrownBy(() -> simulator.simulate(snapshot, 41, MoneyLimits.MAX_WON))
				.isInstanceOfSatisfying(ApiException.class, e -> {
					assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_AMOUNT);
					assertThat(e.field()).isEqualTo("actualAmount");
				});
	}

	@Test
	void unrelatedExpenseOverflowKeepsItsOwnField() {
		var expenses = List.of(new Expense(1, DATE, CAFE, MoneyLimits.MAX_WON, ""),
				new Expense(2, DATE, CAFE, 1, ""));
		var snapshot = new MonthSnapshot(3, plan, expenses, month(null).events(), List.of(CUT));
		assertThatThrownBy(() -> simulator.simulate(snapshot, 41, 10_000))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.field()).isEqualTo("amount"));
	}

	@Test
	void correctingAnUnrepresentableOldBalanceStillReturnsTheNewBalance() {
		var events = List.of(month(Long.MAX_VALUE).events().getFirst(), new Event(42, "기타", DATE, 200_000, null));
		var snapshot = new MonthSnapshot(3, plan, List.of(), events, List.of(CUT));
		var result = simulator.simulate(snapshot, 41, 50_000);
		assertThat(result.availableBefore()).isNull();
		assertThat(result.availableBeforeAdjustment()).isEqualTo(-130_000);
		assertThat(result.shortfall()).isEqualTo(130_000);
	}

	@Test
	void underBudgetComparesAllFourChoicesWithoutChangingTheOriginal() {
		var snapshot = month(null);
		var before = calculator.calculate(snapshot);
		var result = simulator.simulate(snapshot, 41, 90_000);
		assertThat(result).isEqualTo(new SettlementPreviewResponse(2, 41, UNDER, 120_000L, 90_000,
				30_000L, 0L, 30_000, 0, List.of(
				new Option("ADD_SAVING", "일본 여행 저축에 3만 원 추가", Map.of(), 30_000, 0, 0, new BigDecimal("66.0")),
				new Option("INCREASE_HOBBY", "취미 예산 3만 원 늘리기", Map.of(HOBBY, 30_000L), 0, 0, 0, RATE),
				new Option("RESTORE_CAFE", "카페 예산 2만 원 복구", Map.of(CAFE, 20_000L), 0, 0, 10_000, RATE),
				new Option("NONE", "여유 금액으로 유지", Map.of(), 0, 0, 30_000, RATE))));
		assertThat(simulator.simulate(snapshot, 41, 90_000)).isEqualTo(result);
		assertThat(calculator.calculate(snapshot)).isEqualTo(before);
		assertThat(snapshot).isEqualTo(month(null));
	}

	@Test
	void overBudgetOffersCombinedCutOrRetainingTheDeficit() {
		var result = simulator.simulate(month(null), 41, 150_000);
		assertThat(result).isEqualTo(new SettlementPreviewResponse(2, 41, OVER, 120_000L, 150_000,
				-30_000L, 0L, -30_000, 30_000, List.of(
				new Option("CUT_CAFE_FOOD", "카페 2회와 배달 2회 줄이기",
						Map.of(CAFE, -10_000L, FOOD, -20_000L), 0, 0, 0, RATE),
				new Option("NONE", "지출만 기록하고 부족액 유지", Map.of(), 0, 0, -30_000, RATE))));
	}

	@Test
	void reducingAnOverrunOffersTheSameCutsAsSettlingAtTheCorrectAmountInitially() {
		var first = simulator.simulate(month(null), 41, 150_000);
		var corrected = simulator.simulate(month(160_000L), 41, 150_000);
		assertThat(corrected.status()).isEqualTo(OVER);
		assertThat(corrected.availableBefore()).isEqualTo(-40_000);
		assertThat(corrected.shortfall()).isEqualTo(30_000);
		assertThat(corrected.options()).isEqualTo(first.options());
	}

	@ParameterizedTest
	@ValueSource(longs = {110_000, 120_000})
	void loweringAnAmountToOrBelowTheEstimateDoesNotSuggestCutsForOtherCosts(long actual) {
		var events = List.of(month(160_000L).events().getFirst(), new Event(42, "기타", DATE, 20_000, null));
		var snapshot = new MonthSnapshot(3, plan, List.of(), events, List.of(CUT));
		var result = simulator.simulate(snapshot, 41, actual);
		assertThat(result.shortfall()).isPositive();
		assertThat(result.options()).extracting(Option::code).containsExactly("NONE");
	}

	@Test
	void exactAndZeroAreBothValidSettlements() {
		var exact = simulator.simulate(month(null), 41, 120_000);
		assertThat(exact.status()).isEqualTo(EXACT);
		assertThat(exact.difference()).isZero();
		assertThat(exact.options()).extracting(Option::code).containsExactly("NONE");
		var zero = simulator.simulate(month(null), 41, 0);
		assertThat(zero.status()).isEqualTo(UNDER);
		assertThat(option(zero, "NONE").availableAfter()).isEqualTo(120_000);
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 90_000, 120_000, 150_000})
	void repeatingTheSameAmountOnlyOffersNone(long actual) {
		var result = simulator.simulate(month(actual), 41, actual);
		assertThat(result.availableBeforeAdjustment()).isEqualTo(result.availableBefore());
		assertThat(result.options()).extracting(Option::code).containsExactly("NONE");
	}

	@Test
	void higherActualStillUnderEstimateDoesNotAllocateSavingsAgain() {
		var goal = plan.goal();
		var adjusted = new Goal(goal.name(), goal.targetDate(), goal.targetAmount(), goal.savedAmount(), 130_000);
		plan = new Plan(plan.income(), plan.last(), plan.priority(), plan.budget(), adjusted);
		var result = simulator.simulate(month(90_000L), 41, 100_000);
		assertThat(result.status()).isEqualTo(UNDER);
		assertThat(result.difference()).isEqualTo(20_000);
		assertThat(result.availableBefore()).isZero();
		assertThat(result.availableBeforeAdjustment()).isEqualTo(-10_000);
		assertThat(result.shortfall()).isEqualTo(10_000);
		assertThat(result.options()).allMatch(o -> o.code().equals("NONE") || o.code().startsWith("CUT_"));
		assertThat(option(result, "NONE").projectedRateAfter()).isEqualByComparingTo("66");
	}

	@ParameterizedTest
	@CsvSource({"90000,80000,0,10000", "150000,90000,0,30000", "120000,90000,25000,5000"})
	void capsEveryAllocationAtTheSmallestOfThreeLimits(long previous, long actual, long otherCost, long limit) {
		var events = List.of(new Event(41, "약속", DATE, 120_000, previous), new Event(42, "기타", DATE, otherCost, null));
		var snapshot = new MonthSnapshot(3, plan, List.of(), events, List.of(CUT));
		var result = simulator.simulate(snapshot, 41, actual);
		assertThat(option(result, "ADD_SAVING").savingDelta()).isEqualTo(limit);
		assertThat(option(result, "INCREASE_HOBBY").budgetDelta()).containsEntry(HOBBY, limit);
		assertThat(option(result, "RESTORE_CAFE").budgetDelta()).containsEntry(CAFE, Math.min(limit, 20_000));
	}

	@Test
	void onlyRestoresUnrecoveredCutsForThisEvent() {
		var cuts = List.of(new EventCut(41, CAFE, 20_000, 12_000), new EventCut(41, FOOD, 10_000, 10_000),
				new EventCut(42, SHOPPING, 10_000, 0));
		var snapshot = new MonthSnapshot(3, plan, List.of(), month(null).events(), cuts);
		var result = simulator.simulate(snapshot, 41, 90_000);
		assertThat(option(result, "RESTORE_CAFE").budgetDelta()).containsEntry(CAFE, 8_000L);
		assertThat(option(result, "RESTORE_CAFE").availableAfter()).isEqualTo(22_000);
		assertThat(result.options()).extracting(Option::code).doesNotContain("RESTORE_FOOD", "RESTORE_SHOPPING");
	}

	@Test
	void increasesDoNotDoubleChargePreviouslyOverspentAmounts() {
		var spent = new Expense(1, DATE, HOBBY, 70_000, "취미");
		var snapshot = new MonthSnapshot(2, plan, List.of(spent), month(null).events(), List.of(CUT));
		var result = simulator.simulate(snapshot, 41, 90_000);
		assertThat(result.availableBeforeAdjustment()).isEqualTo(20_000);
		assertThat(option(result, "INCREASE_HOBBY").budgetDelta()).containsEntry(HOBBY, 20_000L);
		assertThat(option(result, "INCREASE_HOBBY").availableAfter()).isEqualTo(10_000);
	}

	@Test
	void noGoalOmitsSavingAndExistingSurplusAbsorbsOverspending() {
		plan = new Plan(plan.income(), plan.last(), plan.priority(), plan.budget(), null);
		var under = simulator.simulate(month(null), 41, 90_000);
		assertThat(under.options()).extracting(Option::code).doesNotContain("ADD_SAVING");
		assertThat(under.options()).allMatch(o -> o.projectedRateAfter() == null);
		var over = simulator.simulate(month(null), 41, 150_000);
		assertThat(over.status()).isEqualTo(OVER);
		assertThat(over.availableBeforeAdjustment()).isEqualTo(70_000);
		assertThat(over.shortfall()).isZero();
		assertThat(over.options()).extracting(Option::code).containsExactly("NONE");
	}

	@Test
	void balancesWholeVisitsWithinRemainingCafeAndFoodBudgets() {
		var spent = new Expense(1, DATE, CAFE, 35_000, "커피");
		var snapshot = new MonthSnapshot(2, plan, List.of(spent), month(null).events(), List.of(CUT));
		var result = simulator.simulate(snapshot, 41, 145_000);
		assertThat(option(result, "CUT_CAFE_FOOD").budgetDelta()).isEqualTo(Map.of(CAFE, -5_000L, FOOD, -20_000L));
	}

	@Test
	void exactWonFallbackDoesNotCutMoreThanAvailable() {
		var spent = List.of(new Expense(1, DATE, CAFE, 34_000, "커피"), new Expense(2, DATE, FOOD, 222_000, "식사"),
				new Expense(3, DATE, SHOPPING, 80_000, "옷"), new Expense(4, DATE, SUBSCRIPTION, 40_000, "구독"));
		var snapshot = new MonthSnapshot(2, plan, spent, month(null).events(), List.of(CUT));
		var result = simulator.simulate(snapshot, 41, 133_000);
		assertThat(option(result, "CUT_CAFE_FOOD").budgetDelta()).isEqualTo(Map.of(CAFE, -5_000L, FOOD, -8_000L));
		assertThat(simulator.simulate(snapshot, 41, 134_001).options()).extracting(Option::code).containsExactly("NONE");
	}

	@Test
	void cutsRespectPrioritiesAndRemainingBudgets() {
		var priorities = new EnumMap<>(plan.priority());
		priorities.put(FOOD, Priority.KEEP);
		priorities.put(SUBSCRIPTION, Priority.ESSENTIAL);
		plan = new Plan(plan.income(), plan.last(), priorities, plan.budget(), plan.goal());
		var spent = new Expense(1, DATE, CAFE, 30_000, "카페");
		var snapshot = new MonthSnapshot(2, plan, List.of(spent), month(null).events(), List.of(CUT));
		var result = simulator.simulate(snapshot, 41, 150_000);
		assertThat(result.options()).extracting(Option::code).containsExactly("CUT_SHOPPING", "NONE");
		assertThat(option(result, "CUT_SHOPPING").budgetDelta()).containsEntry(SHOPPING, -30_000L);
	}
}
