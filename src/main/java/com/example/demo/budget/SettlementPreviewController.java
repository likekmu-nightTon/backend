package com.example.demo.budget;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.MonthRequest.VERSION_HEADER;

@RestController
public class SettlementPreviewController {

	private final SettlementPreviewService service;

	public SettlementPreviewController(SettlementPreviewService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/events/{eventId}/settlement/preview")
	public SettlementPreviewResponse preview(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.preview(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId),
				SettlementPreviewRequest.from(body));
	}
}
