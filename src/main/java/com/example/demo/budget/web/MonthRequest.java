package com.example.demo.budget.web;

import com.example.demo.budget.MonthSnapshot;

import static com.example.demo.budget.web.AdjustmentException.Code.*;

public final class MonthRequest {

	public static final String VERSION_HEADER = "X-Plan-Version";

	private MonthRequest() {}

	public static long version(String month, String value) {
		if (!month.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])")) {
			throw new AdjustmentException(INVALID_DATE, "월은 YYYY-MM 형식으로 입력해 주세요.", "month");
		}
		if (value != null && value.matches("[0-9]+")) {
			try {
				return Long.parseLong(value);
			} catch (NumberFormatException outsideLongRange) {
				// 아래에서 형식 오류와 같은 응답을 보낸다.
			}
		}
		throw new AdjustmentException(INVALID_REQUEST, "월 계획 버전을 확인해 주세요.", VERSION_HEADER);
	}

	public static long eventId(String value) {
		if (value.matches("[0-9]+")) {
			try {
				long id = Long.parseLong(value);
				if (id > 0) {
					return id;
				}
			} catch (NumberFormatException outsideLongRange) {
				// 범위를 벗어난 ID도 같은 필드 오류로 처리한다.
			}
		}
		throw new AdjustmentException(INVALID_FIELD, "일정 ID를 확인해 주세요.", "eventId");
	}

	public static void checkVersion(MonthSnapshot snapshot, long expectedVersion) {
		if (snapshot.plan() == null) {
			throw new AdjustmentException(PLAN_REQUIRED, "먼저 월 계획을 저장해 주세요.", null);
		}
		if (snapshot.version() != expectedVersion) {
			throw new AdjustmentException(STALE_VERSION, "월 계획이 변경됐습니다. 다시 조회해 주세요.", VERSION_HEADER);
		}
	}
}
