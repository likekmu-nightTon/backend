package com.example.demo.budget;

import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
public class PlanPreviewController {

	private final PlanPreviewService service;

	public PlanPreviewController(PlanPreviewService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/plan/preview")
	public PlanPreviewResponse preview(@PathVariable String month, @RequestBody JsonNode body) {
		if (!month.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])")) {
			throw new PlanPreviewException("INVALID_DATE", "월은 YYYY-MM 형식으로 입력해 주세요.", "month");
		}
		return service.preview(PlanPreviewRequest.from(body));
	}

	@ExceptionHandler(PlanPreviewException.class)
	@ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
	ErrorResponse invalidInput(PlanPreviewException exception) {
		return new ErrorResponse(exception.code(), exception.getMessage(), exception.field());
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	ErrorResponse malformedJson() {
		return new ErrorResponse("INVALID_REQUEST", "JSON 요청 본문을 확인해 주세요.", null);
	}

	record ErrorResponse(String code, String message, String field) {}
}
