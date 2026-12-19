package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

import static com.example.demo.budget.AdjustmentException.Code.STALE_VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class EventCreateIntegrationTest {

	private static final String MONTH = "9998-10";
	private static final LocalDate DATE = LocalDate.of(9998, 10, 24);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EventService service;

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
		var request = new EventCreateRequest("약속", DATE, 120_000, "CUT_" + category);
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
		var request = new EventCreateRequest("약속", DATE, input, code);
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
		var request = new EventCreateRequest("약속", DATE, 120_000, "CUT_CAFE");
		var first = service.create(MONTH, 1, request);
		var after = verifyPlannedEvent(first, 120_000);
		assertThatThrownBy(() -> service.create(MONTH, 1, request))
				.isInstanceOfSatisfying(AdjustmentException.class, e -> assertThat(e.code).isEqualTo(STALE_VERSION));
		assertThat(reader.loadMonth(MONTH)).isEqualTo(after);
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
