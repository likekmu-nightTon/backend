package com.example.demo.budget.persistence;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;

/** B02·B03에서 공통 월별 조회(#11)와 통합하기 전까지 사용하는 읽기 전용 조회. */
@Repository
public class MonthSnapshotReader {

	private final JdbcTemplate jdbc;

	MonthSnapshotReader(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public MonthSnapshot loadMonth(String month) {
		var headers = jdbc.query("""
				SELECT version, allowance, part_time, other_income FROM monthly_plans WHERE `month` = ?
				""", (rs, row) -> new Header(rs.getLong("version"),
				new Income(rs.getLong("allowance"), rs.getLong("part_time"), rs.getLong("other_income"))), month);
		if (headers.isEmpty()) {
			return new MonthSnapshot(0, null, List.of(), List.of(), List.of());
		}
		var header = headers.getFirst();

		var last = new EnumMap<Category, Long>(Category.class);
		var priorities = new EnumMap<Category, Priority>(Category.class);
		var budgets = new EnumMap<Category, Long>(Category.class);
		jdbc.query("""
				SELECT category, last_amount, priority, budget_amount
				FROM category_budgets WHERE `month` = ?
				""", rs -> {
			Category key = Category.valueOf(rs.getString("category"));
			last.put(key, rs.getLong("last_amount"));
			priorities.put(key, Priority.valueOf(rs.getString("priority")));
			budgets.put(key, rs.getLong("budget_amount"));
		}, month);
		if (budgets.size() != Category.values().length) {
			throw new DataRetrievalFailureException("월별 항목 예산이 누락되었습니다.");
		}

		var goals = jdbc.query("""
				SELECT name, target_date, target_amount, saved_amount, monthly_saving
				FROM savings_goals WHERE `month` = ?
				""", (rs, row) -> new Goal(rs.getString("name"), rs.getObject("target_date", LocalDate.class),
				rs.getLong("target_amount"), rs.getLong("saved_amount"), rs.getLong("monthly_saving")), month);
		var plan = new Plan(header.income(), last, priorities, budgets, goals.isEmpty() ? null : goals.getFirst());

		var expenses = jdbc.query("""
				SELECT expense_id, spent_on, category, amount, memo FROM expenses WHERE `month` = ?
				""", (rs, row) -> new Expense(rs.getLong("expense_id"), rs.getObject("spent_on", LocalDate.class),
				Category.valueOf(rs.getString("category")), rs.getLong("amount"), rs.getString("memo")), month);
		var events = jdbc.query("""
				SELECT event_id, title, event_date, expected_amount, actual_amount FROM events WHERE `month` = ?
				""", (rs, row) -> new Event(rs.getLong("event_id"), rs.getString("title"),
				rs.getObject("event_date", LocalDate.class), rs.getLong("expected_amount"),
				rs.getObject("actual_amount", Long.class)), month);

		var cuts = jdbc.query("""
				SELECT event_id, category, cut_amount, restored_amount FROM event_cuts WHERE `month` = ?
				""", (rs, row) -> new EventCut(rs.getLong("event_id"), Category.valueOf(rs.getString("category")),
				rs.getLong("cut_amount"), rs.getLong("restored_amount")), month);
		return new MonthSnapshot(header.version(), plan, expenses, events, cuts);
	}

	private record Header(long version, Income income) {}
}
