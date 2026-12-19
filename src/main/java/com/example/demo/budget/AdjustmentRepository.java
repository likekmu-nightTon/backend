package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;

import static com.example.demo.budget.AdjustmentException.Code.*;

/** 공통 월별 저장 기능(#11)과 통합할 때 교체할 B02 전용 조회·저장 코드. */
@Repository
class AdjustmentRepository {

	private final JdbcTemplate jdbc;

	AdjustmentRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	MonthSnapshot loadForAdjustment(String month, long expectedVersion) {
		int updated = jdbc.update("""
				UPDATE monthly_plans SET version = version + 1
				WHERE `month` = ? AND version = ?
				""", month, expectedVersion);
		if (updated == 0) {
			Long count = jdbc.queryForObject("SELECT COUNT(*) FROM monthly_plans WHERE `month` = ?", Long.class, month);
			if (count == 0) {
				throw new AdjustmentException(PLAN_REQUIRED, "먼저 월 계획을 저장해 주세요.", null);
			}
			throw new AdjustmentException(STALE_VERSION, "월 계획이 변경됐습니다. 다시 조회해 주세요.", "X-Plan-Version");
		}

		var income = jdbc.queryForObject("""
				SELECT allowance, part_time, other_income FROM monthly_plans WHERE `month` = ?
				""", (rs, row) -> new Income(rs.getLong("allowance"), rs.getLong("part_time"),
				rs.getLong("other_income")), month);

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
			throw new AdjustmentException(SAVE_FAILED, "월별 항목 예산이 누락되었습니다.", null);
		}

		var goals = jdbc.query("""
				SELECT name, target_date, target_amount, saved_amount, monthly_saving
				FROM savings_goals WHERE `month` = ?
				""", (rs, row) -> new Goal(rs.getString("name"), rs.getObject("target_date", LocalDate.class),
				rs.getLong("target_amount"), rs.getLong("saved_amount"), rs.getLong("monthly_saving")), month);
		var plan = new Plan(income, last, priorities, budgets, goals.isEmpty() ? null : goals.getFirst());

		var expenses = jdbc.query("""
				SELECT expense_id, spent_on, category, amount, memo FROM expenses WHERE `month` = ?
				""", (rs, row) -> new Expense(rs.getLong("expense_id"), rs.getObject("spent_on", LocalDate.class),
				Category.valueOf(rs.getString("category")), rs.getLong("amount"), rs.getString("memo")), month);
		var events = jdbc.query("""
				SELECT event_id, title, event_date, expected_amount, actual_amount FROM events WHERE `month` = ?
				""", (rs, row) -> new Event(rs.getLong("event_id"), rs.getString("title"),
				rs.getObject("event_date", LocalDate.class), rs.getLong("expected_amount"),
				rs.getObject("actual_amount", Long.class)), month);

		// 일정 감액 내역은 이미 예산에 반영되어 있으며 일반 지출 조정에는 사용하지 않는다.
		return new MonthSnapshot(Math.incrementExact(expectedVersion), plan, expenses, events, List.of());
	}

	void updateBudget(String month, Category category, long amount) {
		int updated = jdbc.update("""
				UPDATE category_budgets SET budget_amount = ? WHERE `month` = ? AND category = ?
				""", amount, month, category.name());
		if (updated != 1) {
			throw new AdjustmentException(SAVE_FAILED, "항목 예산을 저장할 수 없습니다.", null);
		}
	}
}
