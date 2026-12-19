package com.example.demo.budget.event;

import com.example.demo.budget.Category;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.time.LocalDate;

import static com.example.demo.budget.web.AdjustmentException.Code.NOT_FOUND;
import static com.example.demo.budget.web.AdjustmentException.Code.SAVE_FAILED;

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

	void update(String month, long eventId, String title, LocalDate date, long expectedAmount, boolean settled) {
		int updated;
		if (settled) {
			updated = jdbc.update("""
					UPDATE events SET title = ?, event_date = ?
					WHERE `month` = ? AND event_id = ? AND actual_amount IS NOT NULL
					""", title, date, month, eventId);
		} else {
			updated = jdbc.update("""
					UPDATE events SET title = ?, event_date = ?, expected_amount = ?
					WHERE `month` = ? AND event_id = ? AND actual_amount IS NULL
					""", title, date, expectedAmount, month, eventId);
		}
		if (updated != 1) {
			throw new AdjustmentException(SAVE_FAILED, "일정을 수정할 수 없습니다.", null);
		}
	}

	void delete(String month, long eventId) {
		// 정산액은 일정 행에 있고, 해당 일정의 감액 이력은 외래 키로 함께 삭제된다.
		int deleted = jdbc.update("DELETE FROM events WHERE `month` = ? AND event_id = ?", month, eventId);
		if (deleted == 0) {
			throw new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId");
		}
	}

	void accumulateCut(String month, long eventId, Category category, long amount) {
		// 같은 일정·항목이면 새 감액분만 더하고 이미 복구한 금액은 유지한다.
		int affected = jdbc.update("""
				INSERT INTO event_cuts (`month`, event_id, category, cut_amount)
				VALUES (?, ?, ?, ?)
				ON DUPLICATE KEY UPDATE cut_amount = cut_amount + ?
				""", month, eventId, category.name(), amount, amount);
		if (affected < 1) {
			throw new AdjustmentException(SAVE_FAILED, "일정의 예산 감액 내역을 저장할 수 없습니다.", null);
		}
	}
}
