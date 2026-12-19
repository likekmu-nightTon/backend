package com.example.demo.expense;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthChange.DeleteExpense;
import com.example.demo.month.MonthStore;

@Service
public class ExpenseService {

    private final MonthStore store;
    private final MonthlyCalculator calculator;

    public ExpenseService(MonthStore store, MonthlyCalculator calculator) {
        this.store = store;
        this.calculator = calculator;
    }

    /** 월 합계와 경고까지 계산한 뒤 커밋한다. 계산 실패 시 지출과 버전 증가를 함께 취소한다. */
    @Transactional
    public ExpenseResponse save(String month, long version, MonthChange change) {
        try {
            var result = store.saveMonth(month, version, List.of(change));
            var snapshot = store.loadMonth(month);
            var warnings = calculator.calculate(snapshot).warnings();
            return new ExpenseResponse(result.version(), result.targetId(), warnings);
        } catch (ApiException e) {
            // 정산액을 마지막에 합산해 초과한 경우에도 일반 지출 요청에서 수정할 필드는 amount다.
            if (e.errorCode() == ErrorCode.INVALID_AMOUNT && "actualAmount".equals(e.field())
                    && !(change instanceof DeleteExpense)) {
                throw new ApiException(ErrorCode.INVALID_AMOUNT, e.getMessage(), "amount");
            }
            throw e;
        }
    }
}
