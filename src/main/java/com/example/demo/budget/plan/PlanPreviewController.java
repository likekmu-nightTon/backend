package com.example.demo.budget.plan;

import com.example.demo.budget.openapi.BudgetExamples;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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

	@Operation(operationId = "previewPlan", tags = "월 예산", summary = "B01 · 월 계획 미리보기",
			description = "지난달 지출과 우선순위로 7~8개 항목의 예산 초안을 계산합니다. 저장된 계획과 버전 헤더가 필요 없으며 결과를 저장하지 않습니다.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/PlanPreviewRequest"),
			examples = @ExampleObject(value = BudgetExamples.PLAN)))
	@ApiResponse(responseCode = "200", description = "월 예산 초안", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = BudgetExamples.PLAN_RESULT)))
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
