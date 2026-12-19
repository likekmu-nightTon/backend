package com.example.demo.budget.event;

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
public class EventPreviewController {

	private final EventPreviewService service;

	public EventPreviewController(EventPreviewService service) {
		this.service = service;
	}

	@Operation(operationId = "previewEvent", tags = "일정", summary = "B03 · 일정 등록·수정·삭제 미리보기",
			description = "작업에 맞는 예시를 선택하세요. 수정과 삭제에는 eventId가 필요합니다. 항목별 잔액과 월 여유 금액을 점검합니다. 예상액이 없으면 UNESTIMATED를 반환합니다. 약속비(SOCIAL) 예산을 계획에 넣지 않으면 월 여유 금액만 점검하고, 0원은 약속에 쓰지 않는다는 뜻이므로 약속비 전액을 항목 초과로 계산합니다. 저장하지 않습니다.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/EventPreviewRequest"),
			examples = {
				@ExampleObject(name = "등록", value = BudgetExamples.PREVIEW_CREATE),
				@ExampleObject(name = "수정", value = BudgetExamples.PREVIEW_UPDATE),
				@ExampleObject(name = "삭제", value = BudgetExamples.PREVIEW_DELETE)
			}))
	@ApiResponse(responseCode = "200", description = "변경 전후 여유 금액과 선택 가능한 조정안", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = BudgetExamples.EVENT_RESULT)))
	@PostMapping("/api/v1/months/{month}/events/preview")
	public EventPreviewResponse preview(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.preview(month, MonthRequest.version(month, version), EventPreviewRequest.from(month, body));
	}
}
