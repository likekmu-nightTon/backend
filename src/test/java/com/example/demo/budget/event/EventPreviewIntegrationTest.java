package com.example.demo.budget.event;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.persistence.MonthSnapshotReader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

import static com.example.demo.budget.event.EventPreviewRequest.Action.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class EventPreviewIntegrationTest {

	private static final String MONTH = "9998-11";
	private static final LocalDate DATE = LocalDate.of(9998, 11, 20);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EventPreviewService service;

	@Autowired
	private MonthSnapshotReader reader;

	@Test
	void previewingAllThreeActionsPreservesTheWholeMonthAndVersion() throws Exception {
		MonthSnapshot.Plan plan;
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
		jdbc.update("""
				INSERT INTO monthly_plans (`month`, allowance, part_time, other_income, version)
				VALUES (?, 400000, 300000, 100000, 2)
				""", MONTH);
		for (Category category : Category.values()) {
			long amount = category == Category.CAFE ? 40_000 : plan.budget().get(category);
			jdbc.update("""
					INSERT INTO category_budgets (`month`, category, last_amount, priority, budget_amount)
					VALUES (?, ?, ?, ?, ?)
					""", MONTH, category.name(), plan.last().get(category), plan.priority().get(category).name(), amount);
		}
		jdbc.update("""
				INSERT INTO savings_goals (`month`, name, target_date, target_amount, saved_amount, monthly_saving)
				VALUES (?, '여행', '9999-01-01', 500000, 200000, 100000)
				""", MONTH);
		jdbc.update("INSERT INTO expenses (`month`, category, spent_on, amount) VALUES (?, 'CAFE', ?, 10000)", MONTH, DATE);
		jdbc.update("INSERT INTO events (`month`, title, event_date, expected_amount) VALUES (?, '약속', ?, 120000)", MONTH, DATE);
		long id = jdbc.queryForObject("SELECT event_id FROM events WHERE `month` = ?", Long.class, MONTH);
		jdbc.update("INSERT INTO event_cuts (`month`, event_id, category, cut_amount) VALUES (?, ?, 'CAFE', 20000)", MONTH, id);

		var before = reader.loadMonth(MONTH);
		assertThat(before.eventCuts()).containsExactly(new MonthSnapshot.EventCut(id, Category.CAFE, 20_000, 0));
		var create = new EventPreviewRequest(CREATE, null, "추가", DATE, 20_000L);
		var update = new EventPreviewRequest(UPDATE, id, "저녁", DATE.plusDays(1), 100_000L);
		var delete = new EventPreviewRequest(DELETE, id, null, null, null);
		var first = service.preview(MONTH, 2, create);
		assertThat(first.availableBefore()).isZero();
		assertThat(first.shortfall()).isEqualTo(20_000);
		assertThat(service.preview(MONTH, 2, update).availableBeforeAdjustment()).isEqualTo(20_000);
		assertThat(service.preview(MONTH, 2, delete).availableBeforeAdjustment()).isEqualTo(120_000);
		assertThat(service.preview(MONTH, 2, create)).isEqualTo(first);
		assertThat(reader.loadMonth(MONTH)).isEqualTo(before);
	}
}
