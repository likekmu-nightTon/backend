package com.example.demo.common.money;

import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;

/** 원 단위 입력과 월별 항목 합계의 상한. 잔액이나 증감액에는 적용하지 않는다. */
public final class MoneyLimits {

    public static final long MAX_WON = 1_000_000_000_000L;

    private MoneyLimits() {}

    public static long check(long amount, String field) {
        if (amount < 0 || amount > MAX_WON) {
            throw new ApiException(ErrorCode.INVALID_AMOUNT, "입력 금액이 허용 범위(최대 1조 원)를 벗어났습니다.", field);
        }
        return amount;
    }

    /** 기존 DB에 큰 값이 있어도 long 덧셈 전에 범위를 검사한다. */
    public static long add(long total, long amount, String field) {
        if (total < 0 || amount < 0 || total > MAX_WON - amount) {
            throw new ApiException(ErrorCode.INVALID_AMOUNT, "월별 합계는 1조 원을 넘을 수 없습니다.", field);
        }
        return total + amount;
    }
}
