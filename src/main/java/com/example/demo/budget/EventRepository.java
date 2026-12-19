package com.example.demo.budget;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.time.LocalDate;

import static com.example.demo.budget.AdjustmentException.Code.SAVE_FAILED;

@Repository
class EventRepository {

	private final JdbcTemplate jdbc;

	EventRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	long insert(String month, String title, LocalDate date, long expectedAmount) {
		var keys = new GeneratedKeyHolder();
		int inserted = jdbc.update(connection -> {
			var statement = connection.prepareStatement("""
					INSERT INTO events (`month`, title, event_date, expected_amount, actual_amount)
					VALUES (?, ?, ?, ?, NULL)
					""", Statement.RETURN_GENERATED_KEYS);
			statement.setString(1, month);
			statement.setString(2, title);
			statement.setObject(3, date);
			statement.setLong(4, expectedAmount);
			return statement;
		}, keys);
		Number id = keys.getKey();
		if (inserted != 1 || id == null || id.longValue() <= 0) {
			throw new AdjustmentException(SAVE_FAILED, "일정을 저장할 수 없습니다.", null);
		}
		return id.longValue();
	}

	void insertCut(String month, long eventId, Category category, long amount) {
		int inserted = jdbc.update("""
				INSERT INTO event_cuts (`month`, event_id, category, cut_amount)
				VALUES (?, ?, ?, ?)
				""", month, eventId, category.name(), amount);
		if (inserted != 1) {
			throw new AdjustmentException(SAVE_FAILED, "일정의 예산 감액 내역을 저장할 수 없습니다.", null);
		}
	}
}
