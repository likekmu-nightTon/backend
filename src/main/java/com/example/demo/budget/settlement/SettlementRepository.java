package com.example.demo.budget.settlement;

import com.example.demo.budget.Category;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;
import static com.example.demo.budget.web.AdjustmentException.Code.SAVE_FAILED;

@Repository
class SettlementRepository {

	private final JdbcTemplate jdbc;

	SettlementRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	void updateActualAmount(String month, long eventId, long amount) {
		// 통합 지출 내역에서는 정산한 일정 자체가 한 건의 지출이다.
		int updated = jdbc.update("""
				UPDATE events SET actual_amount = ?
				WHERE `month` = ? AND event_id = ?
				""", amount, month, eventId);
		if (updated != 1) {
			throw new AdjustmentException(SAVE_FAILED, "일정의 실제 지출 금액을 저장할 수 없습니다.", null);
		}
	}

	void restoreCut(String month, long eventId, Category category, long amount) {
		int updated = jdbc.update("""
				UPDATE event_cuts SET restored_amount = restored_amount + ?
				WHERE `month` = ? AND event_id = ? AND category = ?
				  AND cut_amount - restored_amount >= ?
				""", amount, month, eventId, category.name(), amount);
		if (updated != 1) {
			throw new AdjustmentException(INVALID_OPTION, "복구 가능한 예산을 다시 확인해 주세요.", "optionCode");
		}
	}
}
