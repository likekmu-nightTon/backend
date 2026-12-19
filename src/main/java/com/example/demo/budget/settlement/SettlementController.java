package com.example.demo.budget.settlement;

import com.example.demo.budget.web.MonthRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.MonthRequest.VERSION_HEADER;

@RestController
public class SettlementController {

	private final SettlementService service;

	public SettlementController(SettlementService service) {
		this.service = service;
	}

	@Operation(operationId = "settleEvent", tags = "일정 정산", summary = "B08 · 정산 확정 및 재정산",
			description = "B07과 같은 실제 지출, 버전, 일정 ID에 선택한 코드를 더해 보냅니다. 같은 금액으로 다시 정산할 때는 최신 버전과 NONE만 사용할 수 있습니다.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/SettlementRequest"),
			examples = @ExampleObject(value = "{\"actualAmount\":90000,\"optionCode\":\"ADD_SAVING\"}")))
	@ApiResponse(responseCode = "200", description = "정산한 일정과 실제 지출, 새 월 계획 버전", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = "{\"version\":3,\"eventId\":41,\"status\":\"SETTLED\",\"actualAmount\":90000}")))
	@PutMapping("/api/v1/months/{month}/events/{eventId}/settlement")
	public SettlementResponse settle(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.settle(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId),
				SettlementRequest.from(body));
	}
}
