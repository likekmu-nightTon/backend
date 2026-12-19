package com.example.demo.budget.openapi;

import com.example.demo.common.money.MoneyLimits;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BudgetOpenApiTest {

	private static final String BASE = "/api/v1/months/{month}";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ObjectMapper mapper;

	private JsonNode document;

	@BeforeEach
	void loadDocument() throws Exception {
		var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
		document = mapper.readTree(response.getContentAsByteArray());
	}

	@Test
	void documentsAmountLimitsAndTheUnavailableHistoricalBalance() {
		var schemas = document.at("/components/schemas");
		assertThat(schemas.at("/EventSaveRequest/properties/expectedAmount/maximum").asLong())
				.isEqualTo(MoneyLimits.MAX_WON);
		assertThat(schemas.at("/SettlementRequest/properties/actualAmount/maximum").asLong())
				.isEqualTo(MoneyLimits.MAX_WON);
		assertThat(schemas.at("/SettlementPreviewResponse/properties/availableBefore/type")
				.valueStream().map(t -> t.asString()).toList()).containsExactlyInAnyOrder("integer", "null");
	}

	@Test
	void documentsOptionalEstimatesCategoryDeficitsAndSurplusDestinations() {
		var schemas = document.at("/components/schemas");
		assertThat(schemas.at("/EventSaveRequest/required").valueStream().map(JsonNode::asString))
				.doesNotContain("expectedAmount");
		for (String path : new String[]{"/EventSaveRequest/properties/expectedAmount",
				"/SettlementPreviewResponse/properties/expectedAmount", "/SettlementPreviewResponse/properties/difference"}) {
			assertThat(schemas.at(path + "/type").valueStream().map(JsonNode::asString))
					.containsExactlyInAnyOrder("integer", "null");
		}
		assertThat(schemas.at("/EventPreviewResponse/properties").has("categoryImpact")).isTrue();
		assertThat(schemas.at("/AdjustmentRequest/properties/leftover/properties/type/enum")
				.valueStream().map(JsonNode::asString)).containsExactlyInAnyOrder("AVAILABLE", "CATEGORY", "GOAL");
	}

	@Test
	void documentsNullableRateAndBothSettlementExamples() {
		var rate = document.at("/components/schemas/Option/properties/projectedRateAfter/type");
		assertThat(rate.valueStream().map(t -> t.asString()).toList()).containsExactlyInAnyOrder("number", "null");
		var examples = document.path("paths").path(BASE + "/events/{eventId}/settlement/preview")
				.at("/post/responses/200/content/application~1json/examples");
		assertThat(examples.at("/목표 있음/value/options")).isNotEmpty()
				.allMatch(option -> option.path("projectedRateAfter").isNumber());
		assertThat(examples.at("/목표 없음/value/options")).isNotEmpty()
				.allMatch(option -> option.path("projectedRateAfter").isNull())
				.noneMatch(option -> "ADD_SAVING".equals(option.path("code").asString()));
	}

	@Test
	void swaggerUiUsesTheLocalApiDocument() throws Exception {
		mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
				.andExpect(content().string(containsString("swagger-ui")));
		mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value("/v3/api-docs"));
	}

	@ParameterizedTest
	@CsvSource({
			"post, /plan/preview,                       PlanPreviewRequest,       200",
			"post, /adjustments,                        AdjustmentRequest,        200",
			"post, /events/preview,                     EventPreviewRequest,      200",
			"post, /events,                             EventSaveRequest,         201",
			"put,  /events/{eventId},                   EventSaveRequest,         200",
			"delete, /events/{eventId},                 NONE,                     200",
			"post, /events/{eventId}/settlement/preview, SettlementPreviewRequest, 200",
			"put,  /events/{eventId}/settlement,         SettlementRequest,        200"
	})
	void documentsContractsAndExamples(String method, String path, String schema, String status) {
		var operation = document.path("paths").path(BASE + path).path(method);
		assertThat(operation.path("summary").asString("")).isNotBlank();
		boolean plan = path.equals("/plan/preview");
		var parameters = operation.path("parameters");
		assertThat(parameters).extracting(p -> p.path("name").asString()).contains("month");
		if (path.contains("{eventId}")) {
			assertThat(parameters).extracting(p -> p.path("name").asString()).contains("eventId");
		}
		var versions = parameters.valueStream().filter(p -> "X-Plan-Version".equals(p.path("name").asString())).toList();
		assertThat(versions).hasSize(plan ? 0 : 1);
		if (!plan) {
			assertThat(versions.getFirst().path("in").asString()).isEqualTo("header");
			assertThat(versions.getFirst().path("required").asBoolean()).isTrue();
			assertThat(operation.at("/responses/409/content/application~1json/example/code").asString()).isEqualTo("STALE_VERSION");
		}
		if (method.equals("delete")) {
			assertThat(operation.has("requestBody")).isFalse();
		} else {
			assertThat(operation.at("/requestBody/required").asBoolean()).isTrue();
			var media = operation.at("/requestBody/content/application~1json");
			assertThat(media.at("/schema/$ref").asString()).isEqualTo("#/components/schemas/" + schema);
			var model = document.at("/components/schemas/" + schema);
			if (path.equals("/events/preview")) {
				assertThat(model.path("oneOf")).hasSize(3);
				assertThat(media.path("examples")).hasSize(3);
			} else {
				assertThat(model.path("required")).isNotEmpty();
				if (path.equals("/adjustments")) {
					assertThat(model.path("oneOf")).hasSize(2);
					assertThat(model.path("properties").propertyNames()).containsExactlyInAnyOrder("category", "optionCode", "allocations", "leftover");
					assertThat(media.path("example").propertyNames()).containsExactlyInAnyOrder("category", "optionCode");
				} else {
					assertThat(media.path("example").propertyNames()).containsExactlyInAnyOrderElementsOf(model.path("properties").propertyNames());
				}
			}
		}
		var success = operation.at("/responses/" + status + "/content/application~1json");
		assertThat(success.at("/schema/$ref").asString("")).isNotBlank();
		if (path.endsWith("/settlement/preview")) {
			assertThat(success.path("examples")).hasSize(2);
		} else {
			assertThat(success.path("example").isObject()).isTrue();
		}
		for (var response : operation.path("responses").properties()) {
			if (!response.getKey().startsWith("2")) {
				var error = response.getValue().at("/content/application~1json/example");
				assertThat(error.propertyNames()).containsExactlyInAnyOrder("code", "message", "field");
			}
		}
	}

	@Test
	void planExampleRunsWithoutVersionOrSavedMonth() throws Exception {
		var plan = document.path("paths").path(BASE + "/plan/preview").path("post");
		var input = plan.at("/requestBody/content/application~1json/example");
		var expected = plan.at("/responses/200/content/application~1json/example");
		mvc.perform(post(BASE + "/plan/preview", "2026-12").contentType(MediaType.APPLICATION_JSON)
						.content(input.toString()))
				.andExpect(status().isOk()).andExpect(content().json(expected.toString()));
	}
}
