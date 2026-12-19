package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.EventCut;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.persistence.MonthSnapshotReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;

import static com.example.demo.budget.Category.CAFE;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SettlementPreviewController.class)
@Import({SettlementPreviewService.class, SettlementSimulator.class, MonthlyCalculator.class})
class SettlementPreviewControllerTest {

	private static final String PATH = "/api/v1/months/{month}/events/{id}/settlement/preview";
	private static final String MONTH = "2026-12";
	private static final String UNDER = "{\"actualAmount\":90000}";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private MonthSnapshotReader reader;

	private MonthSnapshot snapshot;

	@BeforeEach
	void loadFixture() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var base = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
			var budget = new EnumMap<>(base.budget());
			budget.put(CAFE, 40_000L);
			var plan = new Plan(base.income(), base.last(), base.priority(), budget, base.goal());
			var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 120_000, null);
			snapshot = new MonthSnapshot(2, plan, List.of(), List.of(event), List.of(new EventCut(41, CAFE, 20_000, 0)));
		}
	}

	private ResultActions preview(String id, String body) throws Exception {
		return mvc.perform(post(PATH, MONTH, id).header("X-Plan-Version", 2)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void includesComparisonAndAllOptionFields() throws Exception {
		when(reader.loadMonth(MONTH)).thenReturn(snapshot);
		preview("41", UNDER).andExpect(status().isOk()).andExpect(content().json("""
				{"version":2,"eventId":41,"status":"UNDER","expectedAmount":120000,"actualAmount":90000,
				 "difference":30000,"availableBefore":0,"availableBeforeAdjustment":30000,"shortfall":0,
				 "options":[{"code":"ADD_SAVING","savingDelta":30000,"projectedRateAfter":66},
				    {"code":"INCREASE_HOBBY","budgetDelta":{"HOBBY":30000}},
				    {"code":"RESTORE_CAFE","label":"카페 예산 2만 원 복구","budgetDelta":{"CAFE":20000},
				     "savingDelta":0,"expectedDelta":0,"availableAfter":10000,"projectedRateAfter":60},
				    {"code":"NONE","availableAfter":30000}]}
				"""));
		verify(reader).loadMonth(MONTH);
		verifyNoMoreInteractions(reader);
	}

	@Test
	void previewsCutsForTheRemainingShortfallAfterCorrectingAnOverrun() throws Exception {
		var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 120_000, 160_000L);
		when(reader.loadMonth(MONTH)).thenReturn(new MonthSnapshot(2, snapshot.plan(), List.of(),
				List.of(event), snapshot.eventCuts()));
		preview("41", "{\"actualAmount\":150000}").andExpect(status().isOk()).andExpect(content().json("""
				{"version":2,"status":"OVER","availableBefore":-40000,"availableBeforeAdjustment":-30000,
				 "shortfall":30000,"options":[
				   {"code":"CUT_CAFE_FOOD","budgetDelta":{"CAFE":-10000,"FOOD":-20000},"availableAfter":0},
				   {"code":"NONE","availableAfter":-30000}]}
				"""));
	}

	@Test
	void zeroIsDifferentFromMissingOrNull() throws Exception {
		when(reader.loadMonth(MONTH)).thenReturn(snapshot);
		preview("41", "{\"actualAmount\":0}").andExpect(status().isOk())
				.andExpect(jsonPath("$.actualAmount").value(0)).andExpect(jsonPath("$.availableBeforeAdjustment").value(120_000));
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "\"90000\"", "false", "9223372036854775808"})
	void rejectsInvalidAmountsWithoutReading(String input) throws Exception {
		preview("41", "{\"actualAmount\":" + input + "}").andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT")).andExpect(jsonPath("$.field").value("actualAmount"));
		verifyNoInteractions(reader);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"actualAmount\":null}", "{\"actualAmount\":1,\"optionCode\":\"NONE\"}",
			"{\"actualAmount\":1,\"savingDelta\":30000}", "{\"actualAmount\":1,\"expectedAmount\":2}"})
	void rejectsMissingAmountOrExtraFields(String body) throws Exception {
		preview("41", body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		verifyNoInteractions(reader);
	}

	@Test
	void rejectsInvalidPathMissingHeaderAndMalformedJsonBeforeStorage() throws Exception {
		mvc.perform(post(PATH, MONTH, 41).contentType(MediaType.APPLICATION_JSON).content(UNDER))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		mvc.perform(post(PATH, MONTH, 41).header("X-Plan-Version", "-1").contentType(MediaType.APPLICATION_JSON).content(UNDER))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(post(PATH, "2026-13", 41).header("X-Plan-Version", 2).contentType(MediaType.APPLICATION_JSON).content(UNDER))
				.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_DATE"));
		preview("0", UNDER).andExpect(status().is(422)).andExpect(jsonPath("$.field").value("eventId"));
		preview("41", "{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		verifyNoInteractions(reader);
	}

	@Test
	void distinguishesNoPlanStaleVersionAndMissingEvent() throws Exception {
		when(reader.loadMonth(MONTH)).thenReturn(new MonthSnapshot(0, null, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(3, snapshot.plan(), List.of(), List.of(), List.of()))
				.thenReturn(snapshot);
		preview("41", UNDER).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		preview("41", UNDER).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		preview("42", UNDER).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}
}
