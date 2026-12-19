package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;

import static com.example.demo.budget.settlement.SettlementPreviewResponse.Status.*;
import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_AMOUNT;
import static com.example.demo.budget.web.AdjustmentException.Code.NOT_FOUND;

@Component
class SettlementSimulator {

	private final MonthlyCalculator calculator;

	SettlementSimulator(MonthlyCalculator calculator) {
		this.calculator = calculator;
	}

	/** 확정 시에도 동일한 계산으로 선택지를 재검증할 수 있도록 원본과 저장소를 변경하지 않는다. */
	SettlementPreviewResponse simulate(MonthSnapshot snapshot, long eventId, long actualAmount) {
		var event = snapshot.events().stream()
				.filter(item -> item.eventId() == eventId)
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId"));

		// 상태는 최초 예상액과 비교하고, 이번에 풀리는 돈은 직전 반영액으로 계산한다.
		long difference = event.expectedAmount() - actualAmount;
		var status = difference > 0 ? UNDER : difference == 0 ? EXACT : OVER;
		long previous = event.actualAmount() == null ? event.expectedAmount() : event.actualAmount();
		long released = previous - actualAmount;

		var events = new ArrayList<>(snapshot.events());
		events.set(events.indexOf(event), new Event(eventId, event.title(), event.date(), event.expectedAmount(), actualAmount));
		var changed = new MonthSnapshot(snapshot.version(), snapshot.plan(), snapshot.expenses(), events, snapshot.eventCuts());
		try {
			var result = calculator.calculate(changed);
			long available = result.summary().available();
			// 기존 합계가 잘못된 경우에도 정정 후의 잔액에서 직전 잔액을 역산할 수 있다.
			Long before = previousAvailable(available, released);
			long shortfall = Math.negateExact(Math.min(available, 0));
			long distributable = Math.max(0, Math.min(difference, Math.min(released, available)));
			// 정산액을 낮춰도 예상액을 넘으면 남은 부족액에 대한 절감안을 제시한다. 같은 금액은 재배분하지 않는다.
			boolean canSuggestCuts = released < 0 || (released > 0 && status == OVER);
			var options = SettlementOptionGenerator.options(snapshot, eventId, result, distributable,
					canSuggestCuts ? shortfall : 0);
			return new SettlementPreviewResponse(snapshot.version(), eventId, status, event.expectedAmount(),
					actualAmount, difference, before, available, shortfall, options);
		} catch (ApiException e) {
			// 미정산 일정의 예상액을 더할 때 한도를 넘어도 정산 화면에서 수정할 필드는 actualAmount다.
			if (e.errorCode() == ErrorCode.INVALID_AMOUNT && "expectedAmount".equals(e.field())) {
				throw new ApiException(ErrorCode.INVALID_AMOUNT, e.getMessage(), "actualAmount");
			}
			throw e;
		} catch (ArithmeticException overflow) {
			throw new AdjustmentException(INVALID_AMOUNT, "월별 계산이 가능한 금액을 초과했습니다.", "actualAmount");
		}
	}

	private static Long previousAvailable(long available, long released) {
		try {
			return Math.subtractExact(available, released);
		} catch (ArithmeticException invalidHistory) {
			// 이전 잔액 자체가 long 범위 밖이어도 정상 금액으로의 정정은 허용한다.
			return null;
		}
	}
}
