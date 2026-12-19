package com.example.demo.budget.event;

import com.example.demo.budget.openapi.BudgetExamples;
import com.example.demo.budget.web.MonthRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.MonthRequest.VERSION_HEADER;

@RestController
public class EventController {

	private final EventService service;

	public EventController(EventService service) {
		this.service = service;
	}

	@Operation(operationId = "createEvent", tags = "일정", summary = "B04 · 일정 등록",
			description = "미리보기에 사용한 원래 예상액과 선택한 코드를 보냅니다. 예산 이내이거나 예상액 미입력이면 NONE을 사용합니다. 이후 요청에는 응답의 eventId와 version을 사용하세요.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/EventSaveRequest"),
			examples = @ExampleObject(value = BudgetExamples.CREATE)))
	@ApiResponse(responseCode = "201", description = "등록한 일정 ID와 새 월 계획 버전", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = "{\"version\":2,\"eventId\":41}")))
	@PostMapping("/api/v1/months/{month}/events")
	@ResponseStatus(HttpStatus.CREATED)
	public EventResponse create(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.create(month, MonthRequest.version(month, version), EventSaveRequest.from(month, body));
	}

	@Operation(operationId = "updateEvent", tags = "일정", summary = "B05 · 일정 수정",
			description = "기존 비용을 새 예상액으로 교체합니다. 정산이 끝난 일정은 예상액을 그대로 유지하고 NONE으로 제목·날짜·시간·분류를 변경할 수 있습니다.")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
			schema = @Schema(ref = "#/components/schemas/EventSaveRequest"),
			examples = @ExampleObject(value = BudgetExamples.UPDATE)))
	@ApiResponse(responseCode = "200", description = "수정한 일정 ID와 새 월 계획 버전", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = "{\"version\":3,\"eventId\":41}")))
	@PutMapping("/api/v1/months/{month}/events/{eventId}")
	public EventResponse update(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.update(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId),
				EventSaveRequest.from(month, body));
	}

	@Operation(operationId = "deleteEvent", tags = "일정", summary = "B06 · 일정 삭제",
			description = "일정과 연결된 정산액 및 감액 기록을 삭제합니다. 이미 확정한 항목 예산과 저축 계획은 유지합니다.")
	@ApiResponse(responseCode = "200", description = "삭제한 일정 ID와 새 월 계획 버전", useReturnTypeSchema = true,
			content = @Content(examples = @ExampleObject(value = "{\"version\":4,\"eventId\":41}")))
	@DeleteMapping("/api/v1/months/{month}/events/{eventId}")
	public EventResponse delete(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version) {
		return service.delete(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId));
	}
}
