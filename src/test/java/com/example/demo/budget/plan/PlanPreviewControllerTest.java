package com.example.demo.budget.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PlanPreviewController.class)
@Import(PlanPreviewService.class)
class PlanPreviewControllerTest {

	private static final String PATH = "/api/v1/months/{month}/plan/preview";

	@Autowired
	private MockMvc mvc;

	private final JsonMapper json = JsonMapper.builder().build();
	private ObjectNode body;

	@BeforeEach
	void useLastAndPriorityFromSamplePlan() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var plan = json.readTree(input).get("plan");
			body = json.createObjectNode();
			body.set("last", plan.get("last"));
			body.set("priority", plan.get("priority"));
		}
	}

	private ResultActions preview() throws Exception {
		return mvc.perform(post(PATH, "2026-12").contentType(MediaType.APPLICATION_JSON).content(body.toString()));
	}

	@Test
	void previewsTheSameSampleTwiceWithoutAVersionHeader() throws Exception {
		String expected = """
				{
				  "budget": {
				    "FOOD": 230000, "TRANSIT": 80000, "SUBSCRIPTION": 40000,
				    "SHOPPING": 80000, "CAFE": 60000, "DAILY": 50000, "HOBBY": 60000
				  },
				  "lastTotal": 660000,
				  "budgetTotal": 600000
				}
				""";
		for (int i = 0; i < 2; i++) {
			preview().andExpect(status().isOk())
					.andExpect(content().json(expected, JsonCompareMode.STRICT));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"last", "priority"})
	void rejectsMissingCategory(String key) throws Exception {
		body.get(key).asObject().remove("CAFE");
		expectInvalid("INVALID_FIELD", key + ".CAFE");
	}

	@ParameterizedTest
	@ValueSource(strings = {"last", "priority"})
	void rejectsMissingMap(String key) throws Exception {
		body.remove(key);
		expectInvalid("INVALID_FIELD", key);
	}

	@ParameterizedTest
	@ValueSource(strings = {"last", "priority"})
	void rejectsUnexpectedCategory(String key) throws Exception {
		body.get(key).asObject().put("OTHER", 0);
		expectInvalid("INVALID_FIELD", key);
	}

	@ParameterizedTest
	@ValueSource(strings = {"\"OTHER\"", "null", "1", "{}", "true"})
	void rejectsUnknownOrInvalidPriority(String value) throws Exception {
		body.get("priority").asObject().set("CAFE", json.readTree(value));
		expectInvalid("INVALID_FIELD", "priority.CAFE");
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "5000.0", "\"100\"", "true", "9223372036854775808"})
	void rejectsAmountsThatAreNotNonnegativeLongs(String amount) throws Exception {
		body.get("last").asObject().set("FOOD", json.readTree(amount));
		expectInvalid("INVALID_AMOUNT", "last.FOOD");
	}

	@Test
	void rejectsOverflowWhenIncreasingAnAmount() throws Exception {
		body.get("last").asObject().put("FOOD", Long.MAX_VALUE);
		body.get("priority").asObject().put("FOOD", "INCREASE");
		expectInvalid("INVALID_AMOUNT", "last");
	}

	@ParameterizedTest
	@ValueSource(strings = {"2026-13", "2026-00", "2026-1", "2026-12-01"})
	void rejectsInvalidMonth(String month) throws Exception {
		mvc.perform(post(PATH, month).contentType(MediaType.APPLICATION_JSON).content(body.toString()))
				.andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_DATE"))
				.andExpect(jsonPath("$.field").value("month"));
	}

	@Test
	void malformedJsonIsABadRequest() throws Exception {
		mvc.perform(post(PATH, "2026-12").contentType(MediaType.APPLICATION_JSON).content("{"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
				.andExpect(jsonPath("$.message").isNotEmpty())
				.andExpect(jsonPath("$.field").value(nullValue()));
	}

	private void expectInvalid(String code, String field) throws Exception {
		preview().andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value(code))
				.andExpect(jsonPath("$.message").isNotEmpty())
				.andExpect(jsonPath("$.field").value(field));
	}
}
