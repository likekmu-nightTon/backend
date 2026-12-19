package com.example.demo.budget;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.example.demo.budget.AdjustmentException.Code.*;

/** 공통 월별 저장 기능(#11)과 통합할 때 교체할 B02 전용 저장 코드. */
@Repository
class AdjustmentRepository {

	private final JdbcTemplate jdbc;
	private final MonthSnapshotReader reader;

	AdjustmentRepository(JdbcTemplate jdbc, MonthSnapshotReader reader) {
		this.jdbc = jdbc;
		this.reader = reader;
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

		return reader.loadMonth(month);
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
