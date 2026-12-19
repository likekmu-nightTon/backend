package com.example.demo.budget;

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

import static com.example.demo.budget.MonthRequest.VERSION_HEADER;

@RestController
public class EventController {

	private final EventService service;

	public EventController(EventService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/events")
	@ResponseStatus(HttpStatus.CREATED)
	public EventResponse create(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.create(month, MonthRequest.version(month, version), EventSaveRequest.from(month, body));
	}

	@PutMapping("/api/v1/months/{month}/events/{eventId}")
	public EventResponse update(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.update(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId),
				EventSaveRequest.from(month, body));
	}

	@DeleteMapping("/api/v1/months/{month}/events/{eventId}")
	public EventResponse delete(@PathVariable String month, @PathVariable String eventId,
			@RequestHeader(name = VERSION_HEADER, required = false) String version) {
		return service.delete(month, MonthRequest.version(month, version), MonthRequest.eventId(eventId));
	}
}
