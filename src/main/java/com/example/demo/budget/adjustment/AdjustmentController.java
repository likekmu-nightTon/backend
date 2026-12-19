package com.example.demo.budget.adjustment;

import com.example.demo.budget.web.MonthRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.MonthRequest.VERSION_HEADER;

@RestController
public class AdjustmentController {

	private final AdjustmentService service;

	public AdjustmentController(AdjustmentService service) {
		this.service = service;
	}

	@Operation(operationId = "applyAdjustment", tags = "월 예산", summary = "B02 · 초과 지출 예산 조정",
			description = "예산을 초과한 항목과 해당 경고의 options[].code를 보냅니다. 현재 지출 누계를 기준으로 조정 금액을 다시 계산합니다.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/AdjustmentRequest"),
			examples = @ExampleObject(value = "{\"category\":\"CAFE\",\"optionCode\":\"CUT_FOOD\"}")))
	@ApiResponse(responseCode = "200", description = "조정 후 월 계획 버전", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = "{\"version\":4}")))
	@PostMapping("/api/v1/months/{month}/adjustments")
	public AdjustmentResponse apply(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.apply(month, MonthRequest.version(month, version), AdjustmentRequest.from(body));
	}
}
