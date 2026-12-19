package com.example.demo.budget.event;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.persistence.AdjustmentRepository;
import com.example.demo.budget.web.AdjustmentException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.List;

import static com.example.demo.budget.Category.CAFE;
import static com.example.demo.budget.web.AdjustmentException.Code.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventController.class)
@Import({EventService.class, EventSimulator.class, MonthlyCalculator.class})
class EventControllerTest {

	private static final String PATH = "/api/v1/months/{month}/events";
	private static final String MONTH = "2026-12";
	private static final LocalDate DATE = LocalDate.of(2026, 12, 24);
	private static final String CREATE = """
			{"title":"  크리스마스 약속  ","date":"2026-12-24","expectedAmount":120000,"optionCode":"CUT_CAFE"}
			""";
	private static final String UPDATE = """
			{"title":"크리스마스 저녁","date":"2026-12-25","expectedAmount":100000,"optionCode":"NONE"}
			""";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AdjustmentRepository adjustments;

	@MockitoBean
	private EventRepository events;

	private MonthSnapshot.Plan plan;

	@BeforeEach
	void loadFixture() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
	}

	private void givenExpenses(Expense... expenses) {
		when(adjustments.loadForAdjustment(MONTH, 1))
				.thenReturn(new MonthSnapshot(2, plan, List.of(expenses), List.of(), List.of()));
	}

	private ResultActions create(String body) throws Exception {
		return mvc.perform(post(PATH, MONTH).header("X-Plan-Version", 1)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private ResultActions update(String id, String body) throws Exception {
		return mvc.perform(put(PATH + "/{eventId}", MONTH, id).header("X-Plan-Version", 2)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private void givenEvent(Long actual) {
		var previous = new Event(41, "약속", DATE, 100_000, actual);
		when(adjustments.loadForAdjustment(MONTH, 2))
				.thenReturn(new MonthSnapshot(3, plan, List.of(), List.of(previous), List.of()));
	}

	private ResultActions deleteEvent() throws Exception {
		return mvc.perform(delete(PATH + "/41", MONTH).header("X-Plan-Version", 2));
	}

	@Test
	void deletesWithoutRequestBodyAndReturnsTheDeletedIdAndNewVersion() throws Exception {
		when(adjustments.advanceVersion(MONTH, 2)).thenReturn(3L);
		deleteEvent().andExpect(status().isOk())
				.andExpect(jsonPath("$.eventId").value(41))
				.andExpect(jsonPath("$.version").value(3));
		var order = inOrder(adjustments, events);
		order.verify(adjustments).advanceVersion(MONTH, 2);
		order.verify(events).delete(MONTH, 41);
		verifyNoMoreInteractions(adjustments, events);
	}

	@Test
	void rejectsInvalidDeleteParametersBeforeStorage() throws Exception {
		mvc.perform(delete(PATH + "/41", MONTH)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.field").value("X-Plan-Version"));
		mvc.perform(delete(PATH + "/41", MONTH).header("X-Plan-Version", "-1"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(delete(PATH + "/41", "2026-13").header("X-Plan-Version", 2))
				.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_DATE"));
		mvc.perform(delete(PATH + "/0", MONTH).header("X-Plan-Version", 2))
				.andExpect(status().is(422)).andExpect(jsonPath("$.field").value("eventId"));
		verifyNoInteractions(adjustments, events);
	}

	@Test
	void neverDeletesWhenVersionCheckFails() throws Exception {
		when(adjustments.advanceVersion(MONTH, 2))
				.thenThrow(new AdjustmentException(PLAN_REQUIRED, "계획 없음", null))
				.thenThrow(new AdjustmentException(STALE_VERSION, "버전 충돌", "X-Plan-Version"));
		deleteEvent().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		deleteEvent().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		verifyNoInteractions(events);
	}

	@Test
	void distinguishesMissingEventAndDatabaseFailureOnDelete() throws Exception {
		when(adjustments.advanceVersion(MONTH, 2)).thenReturn(3L);
		doThrow(new AdjustmentException(NOT_FOUND, "해당 월에 일정이 없습니다.", "eventId"))
				.doThrow(new DataIntegrityViolationException("SQL")).when(events).delete(MONTH, 41);
		deleteEvent().andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
				.andExpect(jsonPath("$.field").value("eventId"));
		deleteEvent().andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"));
	}

	@Test
	void updateReturnsTheSameIdAndAppliesOnlyTheAdditionalCost() throws Exception {
		givenEvent(null);
		var body = UPDATE.replace("100000", "120000").replace("NONE", "CUT_CAFE");
		update("41", body).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3))
				.andExpect(jsonPath("$.eventId").value(41));
		verify(adjustments).loadForAdjustment(MONTH, 2);
		verify(events).update(MONTH, 41, "크리스마스 저녁", DATE.plusDays(1), 120_000, false);
		verify(adjustments).updateBudget(MONTH, CAFE, 40_000);
		verify(events).accumulateCut(MONTH, 41, CAFE, 20_000);
		verifyNoMoreInteractions(events, adjustments);
	}

	@Test
	void rejectsWrongIdOrInapplicableOptionsBeforeWriting() throws Exception {
		givenEvent(null);
		update("42", UPDATE).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		update("41", UPDATE.replace("100000", "120000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		update("41", UPDATE.replace("NONE", "CUT_SHOPPING")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verifyNoInteractions(events);
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 90_000, 120_000})
	void settledEventOnlyAllowsMetadataChangesEvenIfOverBudget(long actual) throws Exception {
		givenEvent(actual);
		update("41", UPDATE).andExpect(status().isOk()).andExpect(jsonPath("$.eventId").value(41));
		update("41", UPDATE.replace("100000", "120000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SETTLED_EVENT"))
				.andExpect(jsonPath("$.field").value("expectedAmount"));
		update("41", UPDATE.replace("NONE", "CUT_CAFE")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(events).update(MONTH, 41, "크리스마스 저녁", DATE.plusDays(1), 100_000, true);
		verify(adjustments, times(3)).loadForAdjustment(MONTH, 2);
		verifyNoMoreInteractions(events, adjustments);
	}

	@Test
	void staleUpdateMakesNoEventChanges() throws Exception {
		when(adjustments.loadForAdjustment(MONTH, 2))
				.thenThrow(new AdjustmentException(STALE_VERSION, "버전 충돌", "X-Plan-Version"));
		update("41", UPDATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		verifyNoInteractions(events);
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", "-1", "1.5", "abc", "9223372036854775808"})
	void requiresPositiveEventId(String id) throws Exception {
		update(id, UPDATE).andExpect(status().is(422)).andExpect(jsonPath("$.field").value("eventId"));
		verifyNoInteractions(adjustments, events);
	}

	@Test
	void rejectsInvalidUpdateBodyAndMissingHeader() throws Exception {
		mvc.perform(put(PATH + "/41", MONTH).contentType(MediaType.APPLICATION_JSON).content(UPDATE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		update("41", UPDATE.replace("2026-12-25", "2027-01-01")).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_DATE"));
		update("41", UPDATE.replace("크리스마스 저녁", "  ")).andExpect(status().is(422))
				.andExpect(jsonPath("$.field").value("title"));
		update("41", UPDATE.replace("100000", "-1")).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
		for (String extra : List.of("\"actualAmount\":0", "\"eventId\":42", "\"savingDelta\":-10000")) {
			update("41", UPDATE.replace("}", "," + extra + "}")).andExpect(status().is(422))
					.andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		}
		verifyNoInteractions(adjustments, events);
	}

	@Test
	void createsEventWithTrimmedTitleAndUsesServerCalculatedCut() throws Exception {
		givenExpenses();
		when(events.insert(MONTH, "크리스마스 약속", DATE, 120_000)).thenReturn(41L);
		create(CREATE).andExpect(status().isCreated())
				.andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.eventId").value(41));
		verify(adjustments).loadForAdjustment(MONTH, 1);
		verify(events).insert(MONTH, "크리스마스 약속", DATE, 120_000);
		verify(adjustments).updateBudget(MONTH, CAFE, 40_000);
		verify(events).accumulateCut(MONTH, 41, CAFE, 20_000);
		verifyNoMoreInteractions(events, adjustments);
	}

	@Test
	void recomputesOptionsFromExpensesAtSaveTime() throws Exception {
		givenExpenses(new Expense(8, DATE, CAFE, 40_001, "카페"));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verifyNoInteractions(events);
	}

	@ParameterizedTest
	@ValueSource(strings = {"NONE", "CUT_HOBBY", "CUT_TRANSIT", "USE_AVAILABLE", "UNKNOWN"})
	void rejectsUnavailableOrInsufficientOptions(String code) throws Exception {
		givenExpenses();
		create(CREATE.replace("CUT_CAFE", code)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"))
				.andExpect(jsonPath("$.field").value("optionCode"));
		verifyNoInteractions(events);
	}

	@Test
	void rejectsUnnecessaryAdjustmentIncludingAnAlreadyLoweredAmount() throws Exception {
		givenExpenses();
		var within = CREATE.replace("120000", "100000");
		create(within).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		create(within.replace("CUT_CAFE", "LOWER_EXPECTED")).andExpect(status().isConflict());
		verifyNoInteractions(events);
	}

	@Test
	void distinguishesMissingPlanAndStaleVersion() throws Exception {
		when(adjustments.loadForAdjustment(MONTH, 1))
				.thenThrow(new AdjustmentException(PLAN_REQUIRED, "계획 없음", null))
				.thenThrow(new AdjustmentException(STALE_VERSION, "버전 충돌", "X-Plan-Version"));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		verifyNoInteractions(events);
	}

	@Test
	void reportsStorageErrorsWithoutExposingSql() throws Exception {
		givenExpenses();
		when(events.insert(MONTH, "크리스마스 약속", DATE, 120_000)).thenReturn(41L);
		doThrow(new DataIntegrityViolationException("SQL")).when(events).accumulateCut(MONTH, 41, CAFE, 20_000);
		create(CREATE).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"))
				.andExpect(jsonPath("$.message").value("예산 조정에 실패했습니다. 다시 시도해 주세요."));
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "\"120000\"", "9223372036854775808"})
	void rejectsInvalidAmounts(String amount) throws Exception {
		create(CREATE.replace("120000", amount)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
		verifyNoInteractions(adjustments, events);
	}

	@Test
	void rejectsMissingFieldsAndClientSuppliedChanges() throws Exception {
		for (String body : List.of("{}", CREATE.replace("크리스마스 약속", ""), CREATE.replace("크리스마스 약속", "가".repeat(101)),
				CREATE.replace("CUT_CAFE", " "), CREATE.replace(",\"optionCode\":\"CUT_CAFE\"", ""),
				CREATE.replace("}", ",\"budgetDelta\":{\"CAFE\":-1}}"), CREATE.replace("}", ",\"actualAmount\":0}"),
				CREATE.replace("}", ",\"eventId\":41}"), CREATE.replace("}", ",\"action\":\"CREATE\"}"))) {
			create(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		}
		verifyNoInteractions(adjustments, events);
	}

	@Test
	void validatesMonthDateHeaderAndJsonBeforeStorage() throws Exception {
		mvc.perform(post(PATH, MONTH).contentType(MediaType.APPLICATION_JSON).content(CREATE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		mvc.perform(post(PATH, MONTH).header("X-Plan-Version", "-1").contentType(MediaType.APPLICATION_JSON).content(CREATE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		create("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		for (String date : List.of("2026-11-24", "2026-12-32")) {
			create(CREATE.replace("2026-12-24", date)).andExpect(status().is(422))
					.andExpect(jsonPath("$.code").value("INVALID_DATE"));
		}
		verifyNoInteractions(adjustments, events);
	}
}
