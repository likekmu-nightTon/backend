package com.example.demo.expense;

import java.time.LocalDate;

import com.example.demo.budget.Category;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.json.JsonFields;
import com.example.demo.common.month.Months;

import tools.jackson.databind.JsonNode;

/**
 * A05·A06 요청 본문 {"date","category","amount","memo"} (명세서 5절).
 * memo만 선택이고 생략하면 빈 문자열. 지출일은 경로의 월에 속해야 한다.
 */
record ExpenseRequest(LocalDate date, Category category, long amount, String memo) {

    static final int MEMO_MAX = 500;

    static ExpenseRequest parse(String month, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "요청 본문은 JSON 객체여야 합니다.", null);
        }
        LocalDate date = JsonFields.date(body, "date", "date");
        if (!Months.contains(month, date)) {
            throw new ApiException(ErrorCode.INVALID_DATE, "지출일은 " + month + " 안의 날짜여야 합니다.", "date");
        }
        Category category = JsonFields.code(body, "category", "category", Category.class);
        long amount = JsonFields.amount(body, "amount", "amount", 1, "일반 지출은 1원 이상 입력해 주세요.");
        String memo = JsonFields.optionalText(body, "memo", "memo", MEMO_MAX);
        return new ExpenseRequest(date, category, amount, memo);
    }
}
