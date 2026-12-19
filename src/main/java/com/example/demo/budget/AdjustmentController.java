package com.example.demo.budget;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.MonthRequest.VERSION_HEADER;

@RestController
public class AdjustmentController {

	private final AdjustmentService service;

	public AdjustmentController(AdjustmentService service) {
		this.service = service;
	}

	@PostMapping("/api/v1/months/{month}/adjustments")
	public AdjustmentResponse apply(@PathVariable String month,
			@RequestHeader(name = VERSION_HEADER, required = false) String version,
			@RequestBody JsonNode body) {
		return service.apply(month, MonthRequest.version(month, version), AdjustmentRequest.from(body));
	}
}
