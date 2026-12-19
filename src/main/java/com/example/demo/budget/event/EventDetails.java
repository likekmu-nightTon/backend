package com.example.demo.budget.event;

import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.common.text.NameValidator;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import static com.example.demo.budget.web.AdjustmentException.Code.*;

/** 미리보기와 확정에서 같은 기준으로 검증하는 일정 정보. */
record EventDetails(String title, LocalDate date, long expectedAmount) {

	static EventDetails from(String month, JsonNode body) {
		var name = body.path("title");
		String title = name.isString() ? name.asString().strip() : "";
		if (NameValidator.isBlank(title) || title.codePointCount(0, title.length()) > 100) {
			throw new AdjustmentException(INVALID_FIELD, "일정명은 1~100자로 입력해 주세요.", "title");
		}
		LocalDate date = readDate(month, body.path("date"));
		var amount = body.path("expectedAmount");
		if (amount.isMissingNode() || amount.isNull()) {
			throw new AdjustmentException(INVALID_FIELD, "예상 금액을 입력해 주세요.", "expectedAmount");
		}
		if (!amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() < 0) {
			throw new AdjustmentException(INVALID_AMOUNT, "예상 금액은 0원 이상의 정수로 입력해 주세요.", "expectedAmount");
		}
		return new EventDetails(title, date, MoneyLimits.check(amount.longValue(), "expectedAmount"));
	}

	private static LocalDate readDate(String month, JsonNode value) {
		if (value.isMissingNode() || value.isNull()) {
			throw new AdjustmentException(INVALID_FIELD, "일정 날짜를 입력해 주세요.", "date");
		}
		if (value.isString() && value.asString().startsWith(month + "-")) {
			try {
				return LocalDate.parse(value.asString());
			} catch (DateTimeParseException e) {
				// 잘못된 일자도 해당 월을 벗어난 경우와 같은 오류로 처리한다.
			}
		}
		throw new AdjustmentException(INVALID_DATE, "해당 월의 유효한 날짜를 입력해 주세요.", "date");
	}
}
