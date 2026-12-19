package com.example.demo.budget;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.AdjustmentException.Code.*;

@RestController
public class AdjustmentController {

	private static final String VERSION_HEADER = "X-Plan-Version";
	private final AdjustmentService service;

	public AdjustmentController(AdjustmentService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/adjustments")
	public AdjustmentResponse apply(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		if (!month.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])")) {
			throw new AdjustmentException(INVALID_DATE, "월은 YYYY-MM 형식으로 입력해 주세요.", "month");
		}
		return service.apply(month, parseVersion(version), AdjustmentRequest.from(body));
	}

	private static long parseVersion(String value) {
		if (value != null && value.matches("[0-9]+")) {
			try {
				return Long.parseLong(value);
			} catch (NumberFormatException outsideLongRange) {
				// 아래에서 형식 오류와 같은 응답을 보낸다.
			}
		}
		throw new AdjustmentException(INVALID_REQUEST, "월 계획 버전을 확인해 주세요.", VERSION_HEADER);
	}

	@ExceptionHandler(AdjustmentException.class)
	ResponseEntity<ErrorResponse> invalidAdjustment(AdjustmentException exception) {
		return ResponseEntity.status(exception.code.status)
				.body(new ErrorResponse(exception.code.name(), exception.getMessage(), exception.field));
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
