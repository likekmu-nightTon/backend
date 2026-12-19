package com.example.demo.budget.persistence;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.example.demo.budget.web.AdjustmentException.Code.*;

/** 공통 월별 저장 기능(#11)과 통합하기 전까지 예산 조정과 일정 저장에서 공유하는 버전 검사와 예산 변경. */
@Repository
public class AdjustmentRepository {

	private final JdbcTemplate jdbc;
	private final MonthSnapshotReader reader;

	AdjustmentRepository(JdbcTemplate jdbc, MonthSnapshotReader reader) {
		this.jdbc = jdbc;
		this.reader = reader;
	}

	public MonthSnapshot loadForAdjustment(String month, long expectedVersion) {
		advanceVersion(month, expectedVersion);
		return reader.loadMonth(month);
	}

	/** 호출한 서비스의 트랜잭션에서 월 행을 잠그고 성공할 때 사용할 버전을 반환한다. */
	public long advanceVersion(String month, long expectedVersion) {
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

		return Math.incrementExact(expectedVersion);
	}

	public void updateBudget(String month, Category category, long amount) {
		int updated = jdbc.update("""
				UPDATE category_budgets SET budget_amount = ? WHERE `month` = ? AND category = ?
				""", amount, month, category.name());
		if (updated != 1) {
			throw new AdjustmentException(SAVE_FAILED, "항목 예산을 저장할 수 없습니다.", null);
		}
	}

	public void updateMonthlySaving(String month, long amount) {
		int updated = jdbc.update("UPDATE savings_goals SET monthly_saving = ? WHERE `month` = ?", amount, month);
		if (updated != 1) {
			throw new AdjustmentException(SAVE_FAILED, "월 저축 계획을 저장할 수 없습니다.", null);
		}
	}
}
