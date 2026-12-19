package com.example.demo.budget;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.MonthRequest.VERSION_HEADER;

@RestController
public class EventPreviewController {

	private final EventPreviewService service;

	public EventPreviewController(EventPreviewService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/events/preview")
	public EventPreviewResponse preview(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.preview(month, MonthRequest.version(month, version), EventPreviewRequest.from(month, body));
	}
}
