package com.example.demo.common.month;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.regex.Pattern;

import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;

/**
 * 경로의 {month} 값 검사와 한국 시간 기준 날짜 도우미.
 */
public final class Months {

    /** schema.sql의 ck_plan_month와 같은 규칙: 1000-01 ~ 9999-12. */
    private static final Pattern MONTH = Pattern.compile("^[1-9][0-9]{3}-(0[1-9]|1[0-2])$");

    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private Months() {
    }

    public static boolean isValid(String month) {
        return month != null && MONTH.matcher(month).matches();
    }

    /** 형식이 틀리면 422 INVALID_DATE (field: "month"). 맞으면 YearMonth로 바꿔 준다. */
    public static YearMonth parse(String month) {
        if (!isValid(month)) {
            throw new ApiException(ErrorCode.INVALID_DATE, "월은 YYYY-MM 형식으로 입력해 주세요.", "month");
        }
        return YearMonth.parse(month);
    }

    /** 날짜가 경로의 월에 속하는지 (지출일·일정일 검사용). */
    public static boolean contains(String month, LocalDate date) {
        return date != null && YearMonth.from(date).equals(parse(month));
    }

    /** 한국 시간 기준 오늘. */
    public static LocalDate today() {
        return LocalDate.now(SEOUL);
    }
}
