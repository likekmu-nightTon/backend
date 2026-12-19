package com.example.demo.budget.adjustment;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.web.AdjustmentException;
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
import java.util.EnumMap;
import java.util.List;

import static com.example.demo.budget.Category.CAFE;
import static com.example.demo.budget.Category.FOOD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class AdjustmentIntegrationTest {

	private static final String MONTH = "9998-12";

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private AdjustmentService service;

	@Autowired
	private MonthlyCalculator calculator;

	private MonthSnapshot.Plan plan;

	@BeforeEach
	void insertPlanAndCafeExpenses() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
		jdbc.update("""
				INSERT INTO monthly_plans (`month`, allowance, part_time, other_income, version)
				VALUES (?, 400000, 300000, 100000, 3)
				""", MONTH);
		for (Category category : plan.budget().keySet()) {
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
		jdbc.update("""
				INSERT INTO expenses (`month`, category, spent_on, amount)
				VALUES (?, 'CAFE', '9998-12-18', 50000), (?, 'CAFE', '9998-12-19', 20000)
				""", MONTH, MONTH);
	}

	@ParameterizedTest
	@CsvSource({"CUT_FOOD,220000,100000", "USE_AVAILABLE,230000,90000"})
	void appliesOnceAndClearsOnlyTheWarning(String code, long food, long available) {
		var request = new AdjustmentRequest(CAFE, code);
		assertThat(service.apply(MONTH, 3, request).version()).isEqualTo(4);
		assertThat(jdbc.queryForObject("SELECT version FROM monthly_plans WHERE `month` = ?", Long.class, MONTH))
				.isEqualTo(4L);

		var budgets = new EnumMap<Category, Long>(Category.class);
		jdbc.query("SELECT category, budget_amount FROM category_budgets WHERE `month` = ?", rs -> {
			budgets.put(Category.valueOf(rs.getString(1)), rs.getLong(2));
		}, MONTH);
		assertThat(budgets).containsEntry(FOOD, food).containsEntry(CAFE, 70_000L);
		var expenses = jdbc.query("SELECT expense_id, spent_on, amount FROM expenses WHERE `month` = ?", (rs, row) ->
				new MonthSnapshot.Expense(rs.getLong(1), rs.getObject(2, LocalDate.class), CAFE, rs.getLong(3), ""), MONTH);
		assertThat(expenses).hasSize(2);
		var updated = new MonthSnapshot.Plan(plan.income(), plan.last(), plan.priority(), budgets, plan.goal());
		var result = calculator.calculate(new MonthSnapshot(4, updated, expenses, List.of(), List.of()));
		assertThat(result.summary().available()).isEqualTo(available);
		assertThat(result.summary().actualSpent()).isEqualTo(70_000L);
		assertThat(result.warnings()).isEmpty();

		assertThatThrownBy(() -> service.apply(MONTH, 3, request))
				.isInstanceOfSatisfying(AdjustmentException.class,
						ex -> assertThat(ex.code()).isEqualTo(AdjustmentException.Code.STALE_VERSION));
	}

	@Test
	void checksUnsettledEventsAndSavingsBeforeOfferingAvailableMoney() {
		jdbc.update("""
				INSERT INTO events (`month`, title, event_date, expected_amount)
				VALUES (?, '약속', '9998-12-20', 90001)
				""", MONTH);
		assertThatThrownBy(() -> service.apply(MONTH, 3, new AdjustmentRequest(CAFE, "USE_AVAILABLE")))
				.isInstanceOfSatisfying(AdjustmentException.class,
						ex -> assertThat(ex.code()).isEqualTo(AdjustmentException.Code.INVALID_OPTION));
	}
}
