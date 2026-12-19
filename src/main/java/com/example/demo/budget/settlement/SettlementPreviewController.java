package com.example.demo.budget.settlement;

import com.example.demo.budget.openapi.BudgetExamples;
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
public class SettlementPreviewController {

	private final SettlementPreviewService service;

	public SettlementPreviewController(SettlementPreviewService service) {
		this.service = service;
	}

	@Operation(operationId = "previewSettlement", tags = "일정 정산", summary = "B07 · 정산 미리보기",
			description = "예상액과 실제 지출을 비교합니다. 정산을 수정할 때는 직전 정산액과의 차이만 반영합니다. 응답에서 version과 options[].code를 확인하세요.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/SettlementPreviewRequest"),
			examples = @ExampleObject(value = "{\"actualAmount\":90000}")))
	@ApiResponse(responseCode = "200", description = "예상 대비 차액과 배분 또는 절감 선택지", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = BudgetExamples.SETTLEMENT_RESULT)))
	@PostMapping("/api/v1/months/{month}/events/{eventId}/settlement/preview")
	public SettlementPreviewResponse preview(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.preview(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId),
				SettlementPreviewRequest.from(body));
	}
}
