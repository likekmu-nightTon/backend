package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.CategoryBalance;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.MonthlyCalculation.Warning;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.example.demo.budget.Category.*;
import static com.example.demo.budget.MonthSnapshot.Priority.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonthlyCalculatorTest {

	// 한국 12월 19일 00:00. 시스템 시간대와 무관하게 한국 날짜를 써야 한다.
	private final MonthlyCalculator calculator = new MonthlyCalculator(
			Clock.fixed(Instant.parse("2026-12-18T15:00:00Z"), ZoneOffset.UTC));
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
	private static final Income INCOME = new Income(400_000, 300_000, 100_000);
	private static final Goal TRIP = new Goal("일본 여행", LocalDate.of(2027, 2, 2), 500_000, 200_000, 100_000);
	private static final Map<Category, Long> BUDGET = Map.of(
			FOOD, 230_000L, TRANSIT, 80_000L, SUBSCRIPTION, 40_000L, SHOPPING, 80_000L,
			CAFE, 60_000L, DAILY, 50_000L, HOBBY, 60_000L);

	private static Plan plan(Income income, Goal goal, Map<Category, Long> budget) {
		return new Plan(income,
				Map.of(FOOD, 250_000L, TRANSIT, 80_000L, SUBSCRIPTION, 50_000L, SHOPPING, 100_000L,
						CAFE, 80_000L, DAILY, 50_000L, HOBBY, 50_000L),
				Map.of(FOOD, REDUCE, TRANSIT, ESSENTIAL, SUBSCRIPTION, REDUCE, SHOPPING, REDUCE,
						CAFE, REDUCE, DAILY, ESSENTIAL, HOBBY, INCREASE),
				budget, goal);
	}

	private static MonthSnapshot month(List<Expense> expenses, List<Event> events) {
		return new MonthSnapshot(1, plan(INCOME, TRIP, BUDGET), expenses, events, List.of());
	}

	private static Expense cafe(long id, long amount) {
		return new Expense(id, TODAY, CAFE, amount, "카페");
	}

	@Test
	void readsTheLoadMonthExampleAndReturnsTheThreeHomeFields() throws Exception {
		var json = JsonMapper.builder().build();
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var snapshot = json.readValue(input, MonthSnapshot.class);
			assertThat(snapshot).isEqualTo(month(List.of(), List.of()));

			var output = json.valueToTree(calculator.calculate(snapshot));
			assertThat(output.propertyNames()).containsExactlyInAnyOrder("summary", "categories", "warnings");
			assertThat(output.path("summary").path("available").asLong()).isEqualTo(100_000);
			assertThat(output.path("categories").get(0).path("category").asString()).isEqualTo("FOOD");
			assertThat(output.path("warnings").isArray()).isTrue();
		}
	}

	@Test
	void matchesInitialHomeSummaryAndCategoryOrder() {
		var result = calculator.calculate(month(List.of(), List.of()));
		var summary = result.summary();
		assertThat(summary.incomeTotal()).isEqualTo(800_000);
		assertThat(summary.budgetTotal()).isEqualTo(600_000);
		assertThat(summary.livingCost()).isEqualTo(600_000);
		assertThat(summary.eventCost()).isZero();
		assertThat(summary.actualSpent()).isZero();
		assertThat(summary.available()).isEqualTo(100_000);
		assertThat(summary.daysLeft()).isEqualTo(45L);
		assertThat(summary.currentRate()).isEqualByComparingTo("40");
		assertThat(summary.projectedRate()).isEqualByComparingTo("60");
		assertThat(result.categories()).extracting(CategoryBalance::category)
				.containsExactly(FOOD, TRANSIT, SUBSCRIPTION, SHOPPING, CAFE, DAILY, HOBBY);
		assertThat(result.warnings()).isEmpty();
	}

	@Test
	void spendingExactlyTheBudgetDoesNotWarn() {
		var result = calculator.calculate(month(List.of(cafe(1, 50_000), cafe(2, 10_000)), List.of()));
		assertThat(result.categories()).contains(new CategoryBalance(CAFE, 60_000, 0));
		assertThat(result.warnings()).isEmpty();
		assertThat(result.summary().available()).isEqualTo(100_000);
	}

	@Test
	void onlyExcessSpendingReducesAvailableMoney() {
		var result = calculator.calculate(month(List.of(cafe(1, 50_000), cafe(2, 20_000)), List.of()));
		assertThat(result.categories()).contains(new CategoryBalance(CAFE, 70_000, -10_000));
		var rate = new BigDecimal("60.0");
		assertThat(result.warnings()).containsExactly(new Warning(CAFE, 60_000, 70_000, 10_000, 90_000, List.of(
				new Option("CUT_FOOD", "배달 1회 줄이기", Map.of(FOOD, -10_000L, CAFE, 10_000L), 0, 0, 100_000, rate),
				new Option("CUT_SUBSCRIPTION", "구독비 예산 1만 원 줄이기",
						Map.of(SUBSCRIPTION, -10_000L, CAFE, 10_000L), 0, 0, 100_000, rate),
				new Option("CUT_SHOPPING", "쇼핑 예산 1만 원 줄이기",
						Map.of(SHOPPING, -10_000L, CAFE, 10_000L), 0, 0, 100_000, rate),
				new Option("USE_AVAILABLE", "여유 금액 1만 원 사용",
						Map.of(CAFE, 10_000L), 0, 0, 90_000, rate))));
		assertThat(result.summary().livingCost()).isEqualTo(610_000);
		assertThat(result.summary().actualSpent()).isEqualTo(70_000);
		assertThat(result.summary().available()).isEqualTo(90_000);
	}

	@Test
	void foodExpenseInTheWireframeReducesAvailableByTheExcessOnly() {
		var income = new Income(300_000, 450_000, 100_000);
		var goal = new Goal("오사카 여행", TODAY.plusDays(48), 600_000, 390_000, 0);
		var budget = Map.of(FOOD, 220_000L, TRANSIT, 60_000L, SUBSCRIPTION, 40_000L,
				SHOPPING, 100_000L, CAFE, 0L, DAILY, 100_000L, HOBBY, 90_000L);
		var plan = plan(income, goal, budget);
		// 화면의 약속·행사 예산 12만 원을 명세에 맞춰 정산 4만 원과 예정 8만 원으로 구성한다.
		var events = List.of(new Event(1, "지난 약속", TODAY.minusDays(1), 40_000, 40_000L),
				new Event(2, "예정된 약속", TODAY.plusDays(3), 80_000, null));
		var expenses = new ArrayList<>(List.of(
				new Expense(1, TODAY, FOOD, 182_000, "식비"),
				new Expense(2, TODAY, SUBSCRIPTION, 35_500, "구독"),
				new Expense(3, TODAY, TRANSIT, 48_000, "교통"),
				new Expense(4, TODAY, SHOPPING, 60_000, "쇼핑"),
				new Expense(5, TODAY, HOBBY, 46_500, "취미")));
		var before = calculator.calculate(new MonthSnapshot(1, plan, expenses, events, List.of()));
		assertThat(before.summary().available()).isEqualTo(120_000);
		assertThat(before.summary().actualSpent()).isEqualTo(412_000);
		assertThat(before.categories()).contains(new CategoryBalance(FOOD, 182_000, 38_000));
		assertThat(before.warnings()).isEmpty();

		expenses.add(new Expense(6, TODAY, FOOD, 56_000, "친구 생일 저녁"));
		var after = calculator.calculate(new MonthSnapshot(2, plan, expenses, events, List.of()));
		assertThat(after.summary().available()).isEqualTo(102_000);
		assertThat(after.summary().actualSpent()).isEqualTo(468_000);
		assertThat(after.categories()).contains(new CategoryBalance(FOOD, 238_000, -18_000));
		var rate = new BigDecimal("65.0");
		assertThat(after.warnings()).containsExactly(new Warning(FOOD, 220_000, 238_000, 18_000, 102_000, List.of(
				new Option("CUT_SHOPPING", "쇼핑 예산 18,000원 줄이기",
						Map.of(SHOPPING, -18_000L, FOOD, 18_000L), 0, 0, 120_000, rate),
				new Option("USE_AVAILABLE", "여유 금액 18,000원 사용",
						Map.of(FOOD, 18_000L), 0, 0, 102_000, rate))));
	}

	@Test
	void everyWarningUsesTheFinalNegativeBalance() {
		var expenses = List.of(cafe(1, 70_000), new Expense(2, TODAY, FOOD, 330_000, "식비"));
		var result = calculator.calculate(month(expenses, List.of()));
		assertThat(result.summary().available()).isEqualTo(-10_000);
		assertThat(result.warnings()).hasSize(2);
		assertThat(result.warnings().getFirst())
				.isEqualTo(new Warning(FOOD, 230_000, 330_000, 100_000, -10_000, List.of()));
		var cafeWarning = result.warnings().getLast();
		assertThat(cafeWarning.category()).isEqualTo(CAFE);
		assertThat(cafeWarning.excess()).isEqualTo(10_000);
		assertThat(cafeWarning.available()).isEqualTo(-10_000);
		assertThat(cafeWarning.options()).extracting(Option::code).containsExactly("CUT_SUBSCRIPTION", "CUT_SHOPPING");
		assertThat(cafeWarning.options()).extracting(Option::availableAfter).containsOnly(0L);
	}

	@Test
	void suggestsOnlyUnusedReduceBudgetsAndAcceptsAnExactMatch() {
		var preferences = new EnumMap<>(plan(INCOME, TRIP, BUDGET).priority());
		preferences.put(SHOPPING, KEEP);
		var plan = new Plan(INCOME, BUDGET, preferences, BUDGET, null);
		var expenses = List.of(cafe(1, 50_000), new Expense(2, TODAY, FOOD, 240_000, "식비"),
				new Expense(3, TODAY, SUBSCRIPTION, 30_001, "구독"));
		var snapshot = new MonthSnapshot(1, plan, expenses, List.of(), List.of());
		var options = calculator.calculate(snapshot).warnings().getFirst().options();
		assertThat(options).containsExactly(
				new Option("CUT_CAFE", "커피 2회 줄이기", Map.of(CAFE, -10_000L, FOOD, 10_000L),
						0, 0, 200_000, null),
				new Option("USE_AVAILABLE", "여유 금액 1만 원 사용", Map.of(FOOD, 10_000L),
						0, 0, 190_000, null));
	}

	@Test
	void zeroAfterRecordingTheExpenseStillCoversTheExcess() {
		var events = List.of(new Event(1, "예정", TODAY, 90_000, null));
		var result = calculator.calculate(month(List.of(cafe(1, 70_000)), events));
		assertThat(result.summary().available()).isZero();
		assertThat(result.warnings().getFirst().options()).filteredOn("code", "USE_AVAILABLE")
				.singleElement().extracting(Option::availableAfter).isEqualTo(0L);
	}

	@Test
	void showsExactMoneyForCutsThatDoNotCorrespondToWholeOrders() {
		var result = calculator.calculate(month(List.of(cafe(1, 70_001)), List.of()));
		var food = result.warnings().getFirst().options().getFirst();
		assertThat(food.label()).isEqualTo("식비 예산 10,001원 줄이기");
		assertThat(food.budgetDelta()).containsEntry(FOOD, -10_001L);
	}

	@Test
	void countsPlannedAndSettledEventsOnceAndSeparatelyFromExpenses() {
		var events = List.of(new Event(1, "예정", TODAY, 120_000, null),
				new Event(2, "정산", TODAY, 120_000, 90_000L));
		var result = calculator.calculate(month(List.of(cafe(1, 5_000)), events));
		assertThat(result.summary().eventCost()).isEqualTo(210_000);
		assertThat(result.summary().actualSpent()).isEqualTo(95_000);
		assertThat(result.summary().available()).isEqualTo(-110_000);
		assertThat(result.categories()).contains(new CategoryBalance(CAFE, 5_000, 55_000));
		assertThat(result.warnings()).isEmpty();
	}

	@Test
	void zeroSettlementReleasesTheReservationWithoutReapplyingPreviousCuts() {
		var budget = new EnumMap<>(BUDGET);
		budget.put(CAFE, 40_000L);
		var snapshot = new MonthSnapshot(3, plan(INCOME, TRIP, budget), List.of(),
				List.of(new Event(41, "약속", TODAY, 120_000, 0L)),
				List.of(new EventCut(41, CAFE, 20_000, 0)));
		var summary = calculator.calculate(snapshot).summary();
		assertThat(summary.livingCost()).isEqualTo(580_000);
		assertThat(summary.eventCost()).isZero();
		assertThat(summary.actualSpent()).isZero();
		assertThat(summary.available()).isEqualTo(120_000);
	}

	@Test
	void savingTheSettlementDifferenceOnlyIncreasesProjectedProgress() {
		var budget = new EnumMap<>(BUDGET);
		budget.put(CAFE, 40_000L);
		var goal = new Goal(TRIP.name(), TRIP.targetDate(), TRIP.targetAmount(), TRIP.savedAmount(), 130_000);
		var snapshot = new MonthSnapshot(3, plan(INCOME, goal, budget), List.of(),
				List.of(new Event(41, "약속", TODAY, 120_000, 90_000L)),
				List.of(new EventCut(41, CAFE, 20_000, 0)));
		var summary = calculator.calculate(snapshot).summary();
		assertThat(summary.actualSpent()).isEqualTo(90_000);
		assertThat(summary.available()).isZero();
		assertThat(summary.currentRate()).isEqualByComparingTo("40");
		assertThat(summary.projectedRate()).isEqualByComparingTo("66");
	}

	@Test
	void missingGoalReservesNothingAndHasNoProgressOrDeadline() {
		var snapshot = new MonthSnapshot(1, plan(INCOME, null, BUDGET), List.of(), List.of(), List.of());
		var summary = calculator.calculate(snapshot).summary();
		assertThat(summary.available()).isEqualTo(200_000);
		assertThat(summary.daysLeft()).isNull();
		assertThat(summary.currentRate()).isNull();
		assertThat(summary.projectedRate()).isNull();
	}

	@Test
	void missingPlanProducesAnEmptyHome() {
		var result = calculator.calculate(new MonthSnapshot(0, null, List.of(), List.of(), List.of()));
		assertThat(result.summary()).isNull();
		assertThat(result.categories()).isEmpty();
		assertThat(result.warnings()).isEmpty();
	}

	@Test
	void roundsRatesHalfUpAndKeepsPastDeadlinesAndProgressOver100Percent() {
		var goal = new Goal("목표", TODAY.minusDays(1), 2_000, 1_001, 1_000);
		var snapshot = new MonthSnapshot(1, plan(INCOME, goal, BUDGET), List.of(), List.of(), List.of());
		var summary = calculator.calculate(snapshot).summary();
		assertThat(summary.daysLeft()).isEqualTo(-1L);
		assertThat(summary.currentRate()).isEqualByComparingTo("50.1");
		assertThat(summary.projectedRate()).isEqualByComparingTo("100.1");
	}

	@Test
	void usesLongAmountsAndDoesNotOverflowWhileComputingRates() {
		var goal = new Goal("목표", TODAY, Long.MAX_VALUE, Long.MAX_VALUE, 1);
		var income = new Income(3_000_000_000L, 4_000_000_000L, 0);
		var snapshot = new MonthSnapshot(1, plan(income, goal, BUDGET), List.of(), List.of(), List.of());
		var summary = calculator.calculate(snapshot).summary();
		assertThat(summary.available()).isEqualTo(6_999_399_999L);
		assertThat(summary.daysLeft()).isZero();
		assertThat(summary.projectedRate()).isEqualByComparingTo("100.0");
	}

	@Test
	void overflowingTotalsCannotSilentlyWrapToNegativeAmounts() {
		var income = new Income(Long.MAX_VALUE, 1, 0);
		var snapshot = new MonthSnapshot(1, plan(income, TRIP, BUDGET), List.of(), List.of(), List.of());
		assertThatThrownBy(() -> calculator.calculate(snapshot))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_AMOUNT));
	}

	@Test
	void rejectsOversizedCategoryAndCombinedSpendingEvenWhenEveryInputFits() {
		var atLimit = month(List.of(cafe(1, MoneyLimits.MAX_WON)), List.of());
		assertThat(calculator.calculate(atLimit).summary().actualSpent()).isEqualTo(MoneyLimits.MAX_WON);

		var sameCategory = month(List.of(cafe(1, MoneyLimits.MAX_WON), cafe(2, 1)), List.of());
		var mixed = month(atLimit.expenses(), List.of(new Event(41, "약속", TODAY, 0, 1L)));
		for (var invalid : List.of(sameCategory, mixed)) {
			assertThatThrownBy(() -> calculator.calculate(invalid))
					.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_AMOUNT));
		}
	}

	@Test
	void repeatedCalculationDoesNotChangeTheSnapshotOrItsSourceCollections() {
		var expenses = new ArrayList<>(List.of(cafe(1, 70_000)));
		var budget = new EnumMap<>(BUDGET);
		var snapshot = new MonthSnapshot(1, plan(INCOME, TRIP, budget), expenses, List.of(), List.of());
		var first = calculator.calculate(snapshot);
		assertThat(budget).isEqualTo(BUDGET);
		assertThat(expenses).containsExactly(cafe(1, 70_000));
		budget.put(CAFE, 0L);
		expenses.clear();
		assertThat(snapshot).isEqualTo(month(List.of(cafe(1, 70_000)), List.of()));
		assertThat(calculator.calculate(snapshot)).isEqualTo(first);
	}
}
