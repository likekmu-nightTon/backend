package com.example.demo.budget;

import static com.example.demo.budget.AdjustmentException.Code.INVALID_DATE;
import static com.example.demo.budget.AdjustmentException.Code.INVALID_REQUEST;

final class MonthRequest {

	static final String VERSION_HEADER = "X-Plan-Version";

	private MonthRequest() {}

	static long version(String month, String value) {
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
}
