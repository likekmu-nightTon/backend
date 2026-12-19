package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

import static com.example.demo.budget.AdjustmentException.Code.STALE_VERSION;
import static com.example.demo.budget.EventPreviewRequest.Action.DELETE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class EventSaveIntegrationTest {

	private static final String MONTH = "9998-10";
	private static final LocalDate DATE = LocalDate.of(9998, 10, 24);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EventService service;

	@Autowired
	private EventPreviewService previews;

	@Autowired
	private SettlementPreviewService settlements;

	@Autowired
	private MonthSnapshotReader reader;

	@Autowired
	private MonthlyCalculator calculator;

	@BeforeEach
	void insertPlan() throws Exception {
		MonthSnapshot.Plan plan;
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
		jdbc.update("""
				INSERT INTO monthly_plans (`month`, allowance, part_time, other_income, version)
				VALUES (?, 400000, 300000, 100000, 1)
				""", MONTH);
		for (Category category : Category.values()) {
			jdbc.update("""
					INSERT INTO category_budgets (`month`, category, last_amount, priority, budget_amount)
					VALUES (?, ?, ?, ?, ?)
					""", MONTH, category.name(), plan.last().get(category), plan.priority().get(category).name(),
					plan.budget().get(category));
		}
		jdbc.update("""
				INSERT INTO savings_goals (`month`, name, target_date, target_amount, saved_amount, monthly_saving)
				VALUES (?, '여행', '9999-01-01', 500000, 200000, 100000)
				""", MONTH);
	}

	@ParameterizedTest
	@CsvSource({"CAFE,40000", "SHOPPING,60000", "FOOD,210000", "SUBSCRIPTION,20000"})
	void recordsOnlyTheSelectedCategoryCutAndReservesTheFullEventCost(Category category, long budget) {
		var request = new EventSaveRequest("약속", DATE, 120_000, "CUT_" + category);
		var response = service.create(MONTH, 1, request);
		var result = verifyPlannedEvent(response, 120_000);
		assertThat(result.plan().budget()).containsEntry(category, budget);
		assertThat(result.plan().goal().monthlySaving()).isEqualTo(100_000);
		assertThat(result.eventCuts()).containsExactly(new EventCut(response.eventId(), category, 20_000, 0));
		var summary = calculator.calculate(result).summary();
		assertThat(summary.livingCost()).isEqualTo(580_000);
		assertThat(summary.available()).isZero();
		assertThat(summary.projectedRate()).isEqualByComparingTo("60");
	}

	@ParameterizedTest
	@CsvSource({"NONE,0,0,100000,100000", "NONE,100000,100000,100000,0",
			"LOWER_EXPECTED,120000,100000,100000,0", "REDUCE_SAVING,120000,120000,80000,0"})
	void appliesExpectedOrSavingDeltaOnlyOnce(String code, long input, long expected, long saving, long available) {
		var request = new EventSaveRequest("약속", DATE, input, code);
		var result = verifyPlannedEvent(service.create(MONTH, 1, request), expected);
		assertThat(result.plan().goal().monthlySaving()).isEqualTo(saving);
		assertThat(result.plan().goal().savedAmount()).isEqualTo(200_000);
		assertThat(result.eventCuts()).isEmpty();
		var summary = calculator.calculate(result).summary();
		assertThat(summary.livingCost()).isEqualTo(600_000);
		assertThat(summary.available()).isEqualTo(available);
		assertThat(summary.projectedRate()).isEqualByComparingTo(saving == 80_000 ? "56" : "60");
	}

	@Test
	void rejectsSameVersionRetryAndDoesNotCreateASecondEvent() {
		var request = new EventSaveRequest("약속", DATE, 120_000, "CUT_CAFE");
		var first = service.create(MONTH, 1, request);
		var after = verifyPlannedEvent(first, 120_000);
		assertThatThrownBy(() -> service.create(MONTH, 1, request))
				.isInstanceOfSatisfying(AdjustmentException.class, e -> assertThat(e.code).isEqualTo(STALE_VERSION));
		assertThat(reader.loadMonth(MONTH)).isEqualTo(after);
	}

	@Test
	void replacesOriginalCostWithoutRestoringPastCutsOrInsertingAnotherEvent() {
		long id = createWithCafeCut();
		var before = reader.loadMonth(MONTH);
		assertThat(calculator.calculate(before).summary().available()).isZero();
		var request = new EventSaveRequest("저녁", DATE.plusDays(1), 100_000, "NONE");
		assertThat(service.update(MONTH, 2, id, request)).isEqualTo(new EventResponse(3, id));

		var after = reader.loadMonth(MONTH);
		assertThat(after.version()).isEqualTo(3);
		assertThat(after.events()).containsExactly(new Event(id, "저녁", DATE.plusDays(1), 100_000, null));
		assertThat(after.plan()).isEqualTo(before.plan());
		assertThat(after.eventCuts()).isEqualTo(before.eventCuts());
		var summary = calculator.calculate(after).summary();
		assertThat(summary.eventCost()).isEqualTo(100_000);
		assertThat(summary.available()).isEqualTo(20_000);
		assertThat(summary.actualSpent()).isZero();
	}

	@Test
	void accumulatesOnlyNewCutsByEventAndCategory() {
		long id = createWithCafeCut();
		service.update(MONTH, 2, id, new EventSaveRequest("저녁", DATE, 130_000, "CUT_CAFE"));
		service.update(MONTH, 3, id, new EventSaveRequest("저녁", DATE, 150_000, "CUT_SHOPPING"));

		var result = reader.loadMonth(MONTH);
		assertThat(result.version()).isEqualTo(4);
		assertThat(result.events()).containsExactly(new Event(id, "저녁", DATE, 150_000, null));
		assertThat(result.plan().budget()).containsEntry(Category.CAFE, 30_000L).containsEntry(Category.SHOPPING, 60_000L);
		assertThat(result.eventCuts()).containsExactlyInAnyOrder(
				new EventCut(id, Category.CAFE, 30_000, 0), new EventCut(id, Category.SHOPPING, 20_000, 0));
		assertThat(calculator.calculate(result).summary().available()).isZero();
	}

	@Test
	void preservesEarlierSavingChangesAndAppliesLowerExpectedOnce() {
		var created = service.create(MONTH, 1, new EventSaveRequest("약속", DATE, 120_000, "REDUCE_SAVING"));
		long id = created.eventId();
		service.update(MONTH, 2, id, new EventSaveRequest("저녁", DATE, 130_000, "REDUCE_SAVING"));
		service.update(MONTH, 3, id, new EventSaveRequest("식사", DATE, 150_000, "LOWER_EXPECTED"));

		var result = reader.loadMonth(MONTH);
		assertThat(result.events()).containsExactly(new Event(id, "식사", DATE, 130_000, null));
		assertThat(result.plan().goal().monthlySaving()).isEqualTo(70_000);
		assertThat(result.plan().goal().savedAmount()).isEqualTo(200_000);
		assertThat(result.eventCuts()).isEmpty();
		assertThat(calculator.calculate(result).summary().available()).isZero();
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 90_000, 150_000})
	void editingSettledEventPreservesBothAmountsAndExistingBudget(long actual) {
		long id = createWithCafeCut();
		jdbc.update("UPDATE events SET actual_amount = ? WHERE `month` = ? AND event_id = ?", actual, MONTH, id);
		var before = reader.loadMonth(MONTH);
		var request = new EventSaveRequest("저녁", DATE.plusDays(1), 120_000, "NONE");
		assertThat(service.update(MONTH, 2, id, request)).isEqualTo(new EventResponse(3, id));
		var after = reader.loadMonth(MONTH);
		assertThat(after.events()).containsExactly(new Event(id, "저녁", DATE.plusDays(1), 120_000, actual));
		assertThat(after.plan()).isEqualTo(before.plan());
		assertThat(after.eventCuts()).isEqualTo(before.eventCuts());
		assertThat(calculator.calculate(after).summary()).isEqualTo(calculator.calculate(before).summary());
	}

	@Test
	void staleEditCannotDuplicateAnExistingCut() {
		long id = createWithCafeCut();
		var edit = new EventSaveRequest("저녁", DATE, 130_000, "CUT_CAFE");
		service.update(MONTH, 2, id, edit);
		var beforeRetry = reader.loadMonth(MONTH);
		assertThatThrownBy(() -> service.update(MONTH, 2, id, edit))
				.isInstanceOfSatisfying(AdjustmentException.class, e -> assertThat(e.code).isEqualTo(STALE_VERSION));
		assertThat(reader.loadMonth(MONTH)).isEqualTo(beforeRetry);
	}

	@Test
	void settlementPreviewsReadTheSavedCutsAndPreserveAllRows() {
		long id = createWithCafeCut();
		var before = reader.loadMonth(MONTH);
		var request = new SettlementPreviewRequest(90_000);
		var first = settlements.preview(MONTH, 2, id, request);
		assertThat(first.options()).extracting(MonthlyCalculation.Option::code)
				.containsExactly("ADD_SAVING", "INCREASE_HOBBY", "RESTORE_CAFE", "NONE");
		assertThat(settlements.preview(MONTH, 2, id, request)).isEqualTo(first);
		assertThat(settlements.preview(MONTH, 2, id, new SettlementPreviewRequest(150_000)).shortfall()).isEqualTo(30_000);
		assertThat(reader.loadMonth(MONTH)).isEqualTo(before);
	}

	@Test
	void deletingPlannedEventReleasesItsCostAndKeepsTheConfirmedBudget() {
		long id = createWithCafeCut();
		var before = reader.loadMonth(MONTH);
		var preview = previews.preview(MONTH, 2, new EventPreviewRequest(DELETE, id, null, null, null));
		assertThat(preview.availableBefore()).isZero();
		assertThat(preview.availableBeforeAdjustment()).isEqualTo(120_000);
		assertThat(preview.options()).isEmpty();
		assertThat(reader.loadMonth(MONTH)).isEqualTo(before);

		assertThat(service.delete(MONTH, 2, id)).isEqualTo(new EventResponse(3, id));
		var after = reader.loadMonth(MONTH);
		assertThat(after.version()).isEqualTo(3);
		assertThat(after.events()).isEmpty();
		assertThat(after.eventCuts()).isEmpty();
		assertThat(after.plan()).isEqualTo(before.plan());
		assertThat(after.plan().budget()).containsEntry(Category.CAFE, 40_000L);
		var summary = calculator.calculate(after).summary();
		assertThat(summary.available()).isEqualTo(preview.availableBeforeAdjustment());
		assertThat(summary.eventCost()).isZero();
		assertThat(summary.actualSpent()).isZero();
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 90_000, 150_000})
	void deletingSettlementRemovesOnlyItsActualAmountAndLinkedCuts(long actual) {
		long id = createWithCafeCut();
		service.update(MONTH, 2, id, new EventSaveRequest("저녁", DATE, 130_000, "CUT_SHOPPING"));
		service.update(MONTH, 3, id, new EventSaveRequest("저녁", DATE, 140_000, "REDUCE_SAVING"));
		long otherId = service.create(MONTH, 4, new EventSaveRequest("점심", DATE, 10_000, "CUT_FOOD")).eventId();
		jdbc.update("UPDATE events SET actual_amount = ? WHERE `month` = ? AND event_id = ?", actual, MONTH, id);
		jdbc.update("INSERT INTO expenses (`month`, category, spent_on, amount) VALUES (?, 'CAFE', ?, 5000)", MONTH, DATE);
		var before = reader.loadMonth(MONTH);
		assertThat(before.eventCuts()).hasSize(3);
		var original = calculator.calculate(before).summary();

		assertThat(service.delete(MONTH, 5, id)).isEqualTo(new EventResponse(6, id));
		var after = reader.loadMonth(MONTH);
		assertThat(after.version()).isEqualTo(6);
		assertThat(after.events()).containsExactly(new Event(otherId, "점심", DATE, 10_000, null));
		assertThat(after.eventCuts()).containsExactly(new EventCut(otherId, Category.FOOD, 10_000, 0));
		assertThat(after.expenses()).isEqualTo(before.expenses());
		assertThat(after.plan()).isEqualTo(before.plan());
		assertThat(after.plan().goal().monthlySaving()).isEqualTo(90_000);
		var summary = calculator.calculate(after).summary();
		assertThat(summary.eventCost()).isEqualTo(10_000);
		assertThat(summary.actualSpent()).isEqualTo(5_000);
		assertThat(original.actualSpent() - summary.actualSpent()).isEqualTo(actual);
		assertThat(summary.available() - original.available()).isEqualTo(actual);
	}

	@Test
	void duplicateDeleteWithTheSameVersionCannotAdvanceTheMonthTwice() {
		long id = createWithCafeCut();
		service.delete(MONTH, 2, id);
		var after = reader.loadMonth(MONTH);
		assertThatThrownBy(() -> service.delete(MONTH, 2, id))
				.isInstanceOfSatisfying(AdjustmentException.class, e -> assertThat(e.code).isEqualTo(STALE_VERSION));
		assertThat(reader.loadMonth(MONTH)).isEqualTo(after);
	}

	private long createWithCafeCut() {
		return service.create(MONTH, 1, new EventSaveRequest("약속", DATE, 120_000, "CUT_CAFE")).eventId();
	}

	private MonthSnapshot verifyPlannedEvent(EventResponse response, long amount) {
		assertThat(response.eventId()).isPositive();
		assertThat(response.version()).isEqualTo(2);
		var result = reader.loadMonth(MONTH);
		assertThat(result.version()).isEqualTo(response.version());
		assertThat(result.events()).containsExactly(new Event(response.eventId(), "약속", DATE, amount, null));
		assertThat(result.expenses()).isEmpty();
		var summary = calculator.calculate(result).summary();
		assertThat(summary.eventCost()).isEqualTo(amount);
		assertThat(summary.actualSpent()).isZero();
		return result;
	}
}
