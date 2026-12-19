package com.example.demo.budget.openapi;

import com.example.demo.DbTest;
import com.example.demo.budget.Category;
import com.example.demo.common.money.MoneyLimits;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PlanExpenseOpenApiTest extends DbTest {

	private static final String BASE = "/api/v1/months/{month}";
	private static final String MONTH = "2026-12";
	private static final String PREVIEW = "/events/{eventId}/settlement/preview";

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
	void emptyHomeAllowsNullReferencesWithoutChangingTheSamplePlan() throws Exception {
		var home = read("/home");
		assertThat(home.path("plan").isNull()).isTrue();
		assertThat(home.path("summary").isNull()).isTrue();
		assertNullableReference("HomeResponse", "plan", "PlanView");
		assertNullableReference("HomeResponse", "summary", "Summary");
		assertNullableReference("PlanView", "goal", "GoalView");

		assertThat(operation("/sample", "get").at("/responses/200/content/application~1json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/PlanView");
		assertThat(read("/sample").path("goal").isObject()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {"목표 있음", "목표 없음"})
	void homeSummaryMatchesNullableGoalMetrics(String example) throws Exception {
		var plan = body("/plan", "put").path("examples").path(example).path("value");
		send(put(BASE + "/plan", MONTH), 0, plan, 200);
		var home = read("/home");
		assertThat(home.at("/plan/goal")).isEqualTo(plan.path("goal"));
		var summary = home.path("summary");
		if (example.equals("목표 없음")) {
			for (var field : List.of("daysLeft", "currentRate", "projectedRate")) {
				assertThat(summary.path(field).isNull()).as(field).isTrue();
			}
		} else {
			assertThat(summary.path("daysLeft").isIntegralNumber()).isTrue();
			assertThat(summary.path("currentRate").isNumber()).isTrue();
			assertThat(summary.path("projectedRate").isNumber()).isTrue();
		}
		assertNullableType("Summary", "daysLeft", "integer");
		assertNullableType("Summary", "currentRate", "number");
		assertNullableType("Summary", "projectedRate", "number");
	}

	@Test
	void historyDistinguishesPlannedEventsFromZeroWonSettlements() throws Exception {
		var plan = body("/plan", "put").at("/examples/목표 없음/value");
		send(put(BASE + "/plan", MONTH), 0, plan, 200);
		send(post(BASE + "/expenses", MONTH), 1, body("/expenses", "post").path("example"), 201);
		var event = send(post(BASE + "/events", MONTH), 2, body("/events", "post").path("example"), 201);

		var planned = read("/events").at("/items/0");
		assertThat(planned.path("status").asString()).isEqualTo("PLANNED");
		assertThat(planned.path("actualAmount").isNull()).isTrue();
		var expenses = read("/expenses").path("items");
		assertThat(expenses).hasSize(1);
		assertThat(expenses.at("/0/kind").asString()).isEqualTo("EXPENSE");
		assertThat(expenses.at("/0/category").asString()).isEqualTo("CAFE");

		var zero = mapper.createObjectNode().put("actualAmount", 0).put("optionCode", "NONE");
		send(put(BASE + "/events/{id}/settlement", MONTH, event.path("eventId").asLong()),
				event.path("version").asLong(), zero, 200);
		var settled = read("/events").at("/items/0");
		assertThat(settled.path("status").asString()).isEqualTo("SETTLED");
		assertThat(settled.path("actualAmount").isIntegralNumber()).isTrue();
		assertThat(settled.path("actualAmount").asLong()).isZero();
		var entry = read("/expenses").at("/items/0");
		assertThat(entry.path("kind").asString()).isEqualTo("EVENT");
		assertThat(entry.path("category").isNull()).isTrue();
		assertNullableType("HistoryItem", "category", "string");
		assertNullableType("EventItem", "actualAmount", "integer");

		for (var request : List.of("SettlementPreviewRequest", "SettlementRequest")) {
			var schema = document.at("/components/schemas/" + request);
			assertThat(strings(schema.path("required"))).contains("actualAmount");
			assertThat(schema.at("/properties/actualAmount/type").asString()).isEqualTo("integer");
		}
	}

	@Test
	void documentsPlanAndExpenseFieldsInsteadOfJsonNode() {
		var schemas = document.at("/components/schemas");
		assertRequest("/plan", "put", "PlanSaveRequest");
		assertRequest("/expenses", "post", "ExpenseSaveRequest");
		assertRequest("/expenses/{expenseId}", "put", "ExpenseSaveRequest");

		var plan = schemas.path("PlanSaveRequest");
		assertThat(strings(plan.path("required"))).containsExactlyInAnyOrder("income", "last", "priority", "budget", "goal");
		var fields = plan.path("properties");
		assertThat(strings(fields.at("/income/required"))).containsExactlyInAnyOrder("allowance", "partTime", "other");
		var categories = Arrays.stream(Category.values()).map(Enum::name).toList();
		for (var field : List.of("last", "priority", "budget")) {
			assertThat(strings(fields.path(field).path("required"))).containsExactlyInAnyOrder(
					"FOOD", "TRANSIT", "SUBSCRIPTION", "SHOPPING", "DAILY", "HOBBY");
			assertThat(fields.path(field).path("properties").propertyNames()).containsExactlyInAnyOrderElementsOf(categories);
			assertThat(fields.path(field).path("anyOf")).hasSize(2);
			assertThat(fields.path(field).path("additionalProperties").asBoolean(true)).isFalse();
		}
		assertThat(strings(fields.at("/priority/properties/CAFE/enum")))
				.containsExactlyInAnyOrder("ESSENTIAL", "KEEP", "REDUCE", "INCREASE");
		assertAmount(fields.at("/budget/properties/CAFE"), 0);
		var goal = fields.path("goal");
		assertThat(strings(goal.path("type"))).containsExactlyInAnyOrder("object", "null");
		assertThat(strings(goal.path("required"))).containsExactlyInAnyOrder(
				"name", "targetDate", "targetAmount", "savedAmount", "monthlySaving");
		assertThat(goal.at("/properties/name/maxLength").asInt()).isEqualTo(100);
		assertAmount(goal.at("/properties/targetAmount"), 1);

		var expense = schemas.path("ExpenseSaveRequest");
		assertThat(strings(expense.path("required"))).containsExactlyInAnyOrder("date", "category", "amount");
		assertThat(expense.at("/properties/date/format").asString()).isEqualTo("date");
		assertThat(strings(expense.at("/properties/category/enum"))).containsExactlyInAnyOrderElementsOf(categories);
		assertAmount(expense.at("/properties/amount"), 1);
		assertThat(strings(expense.at("/properties/memo/type"))).containsExactlyInAnyOrder("string", "null");
		assertThat(expense.at("/properties/memo/maxLength").asInt()).isEqualTo(500);
	}

	@ParameterizedTest
	@ValueSource(strings = {"목표 있음", "목표 없음"})
	void runsDocumentedExamplesThroughSettlementPreview(String example) throws Exception {
		var plan = body("/plan", "put").path("examples").path(example).path("value");
		var saved = send(put(BASE + "/plan", MONTH), 0, plan, 200);
		assertThat(saved.path("version").asLong()).isOne();
		if (example.equals("목표 없음")) {
			assertThat(plan.path("goal").isNull()).isTrue();
			var created = send(post(BASE + "/expenses", MONTH), 1, body("/expenses", "post").path("example"), 201);
			long id = created.path("expenseId").asLong();
			saved = send(put(BASE + "/expenses/{id}", MONTH, id), created.path("version").asLong(),
					body("/expenses/{expenseId}", "put").path("example"), 200);
			assertThat(saved.path("expenseId").asLong()).isEqualTo(id);
		}
		var event = send(post(BASE + "/events", MONTH), saved.path("version").asLong(),
				body("/events", "post").path("example"), 201);
		long eventId = event.path("eventId").asLong();
		var expected = (ObjectNode) operation(PREVIEW, "post").at("/responses/200/content/application~1json/examples")
				.path(example).path("value").deepCopy();
		expected.put("eventId", eventId);
		mvc.perform(post(BASE + PREVIEW, MONTH, eventId).header("X-Plan-Version", event.path("version").asLong())
						.contentType(MediaType.APPLICATION_JSON).content(body(PREVIEW, "post").path("example").toString()))
				.andExpect(status().isOk()).andExpect(content().json(expected.toString(), JsonCompareMode.STRICT));
	}

	private JsonNode read(String path) throws Exception {
		var response = mvc.perform(get(BASE + path, MONTH)).andExpect(status().isOk()).andReturn().getResponse();
		return mapper.readTree(response.getContentAsByteArray());
	}

	private JsonNode send(MockHttpServletRequestBuilder request, long version, JsonNode body, int statusCode) throws Exception {
		var response = mvc.perform(request.header("X-Plan-Version", version).contentType(MediaType.APPLICATION_JSON)
						.content(body.toString())).andExpect(status().is(statusCode)).andReturn().getResponse();
		return mapper.readTree(response.getContentAsByteArray());
	}

	private JsonNode operation(String path, String method) {
		return document.path("paths").path(BASE + path).path(method);
	}

	private JsonNode body(String path, String method) {
		return operation(path, method).at("/requestBody/content/application~1json");
	}

	private void assertRequest(String path, String method, String schema) {
		var operation = operation(path, method);
		assertThat(operation.at("/requestBody/required").asBoolean()).isTrue();
		assertThat(body(path, method).at("/schema/$ref").asString()).isEqualTo("#/components/schemas/" + schema);
		assertThat(operation.path("parameters")).anyMatch(p -> "X-Plan-Version".equals(p.path("name").asString())
				&& "header".equals(p.path("in").asString()) && p.path("required").asBoolean());
	}

	private void assertNullableReference(String model, String field, String target) {
		var property = document.at("/components/schemas/" + model + "/properties/" + field);
		assertThat(property.propertyNames()).doesNotContain("$ref", "allOf", "type");
		assertThat(property.path("oneOf")).as("%s.%s", model, field).hasSize(2)
				.anyMatch(item -> ("#/components/schemas/" + target).equals(item.path("$ref").asString("")))
				.anyMatch(item -> "null".equals(item.path("type").asString("")));
		var referenced = document.at("/components/schemas/" + target);
		assertThat(referenced.path("type").asString()).isEqualTo("object");
		assertThat(referenced.path("properties")).isNotEmpty();
	}

	private void assertNullableType(String model, String field, String type) {
		var property = document.at("/components/schemas/" + model + "/properties/" + field);
		assertThat(strings(property.path("type"))).as("%s.%s", model, field).containsExactlyInAnyOrder(type, "null");
		if (type.equals("integer")) {
			assertThat(property.path("format").asString()).isEqualTo("int64");
		}
	}

	private static void assertAmount(JsonNode schema, long minimum) {
		assertThat(schema.path("type").asString()).isEqualTo("integer");
		assertThat(schema.path("minimum").asLong(-1)).isEqualTo(minimum);
		assertThat(schema.path("maximum").asLong()).isEqualTo(MoneyLimits.MAX_WON);
	}

	private static List<String> strings(JsonNode values) {
		return values.valueStream().map(value -> value.asString()).toList();
	}
}
