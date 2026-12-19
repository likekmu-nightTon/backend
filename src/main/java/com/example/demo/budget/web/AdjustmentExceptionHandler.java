package com.example.demo.budget.web;

import com.example.demo.budget.adjustment.AdjustmentController;
import com.example.demo.budget.event.EventController;
import com.example.demo.budget.event.EventPreviewController;
import com.example.demo.budget.settlement.SettlementController;
import com.example.demo.budget.settlement.SettlementPreviewController;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.example.demo.budget.web.AdjustmentException.Code.*;

@Order(0)
@RestControllerAdvice(assignableTypes = {AdjustmentController.class, EventPreviewController.class, EventController.class,
		SettlementPreviewController.class, SettlementController.class})
class AdjustmentExceptionHandler {

	@ExceptionHandler(AdjustmentException.class)
	ResponseEntity<ErrorResponse> invalidAdjustment(AdjustmentException exception) {
		return ResponseEntity.status(exception.code().status)
				.body(new ErrorResponse(exception.code().name(), exception.getMessage(), exception.field));
	}

	// 공통 저장소에서 발생한 오류에도 B API의 기존 입력 필드와 저장 실패 메시지를 유지한다.
	@ExceptionHandler(ApiException.class)
	ResponseEntity<ErrorResponse> monthError(ApiException exception) {
		var code = exception.errorCode();
		String field = switch (code) {
			case STALE_VERSION -> MonthRequest.VERSION_HEADER;
			case NOT_FOUND -> exception.field() == null ? "eventId" : exception.field();
			case INVALID_OPTION -> exception.field() == null ? "optionCode" : exception.field();
			default -> exception.field();
		};
		var body = code == ErrorCode.SAVE_FAILED
				? saveFailed() : new ErrorResponse(code.name(), exception.getMessage(), field);
		return ResponseEntity.status(code.status()).body(body);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	ErrorResponse malformedJson() {
		return new ErrorResponse(INVALID_REQUEST.name(), "JSON 요청 본문을 확인해 주세요.", null);
	}

	@ExceptionHandler({DataAccessException.class, TransactionException.class, ArithmeticException.class})
	@ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
	ErrorResponse saveFailed() {
		return new ErrorResponse(SAVE_FAILED.name(), "예산 조정에 실패했습니다. 다시 시도해 주세요.", null);
	}

	record ErrorResponse(String code, String message, String field) {}
}
