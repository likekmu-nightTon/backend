package com.example.demo.budget.event;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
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
import java.util.List;

import static com.example.demo.budget.Category.CAFE;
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
	private MonthStore store;

	private MonthSnapshot.Plan plan;

	@BeforeEach
	void loadFixture() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
	}

	private void givenExpenses(Expense... expenses) {
		when(store.loadMonth(MONTH))
				.thenReturn(new MonthSnapshot(1, plan, List.of(expenses), List.of(), List.of()));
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
		when(store.loadMonth(MONTH))
				.thenReturn(new MonthSnapshot(2, plan, List.of(), List.of(previous), List.of()));
	}

	private ResultActions deleteEvent() throws Exception {
		return mvc.perform(delete(PATH + "/41", MONTH).header("X-Plan-Version", 2));
	}

	@Test
	void deletesWithoutRequestBodyAndReturnsTheDeletedIdAndNewVersion() throws Exception {
		when(store.saveMonth(MONTH, 2, List.of(new DeleteEvent(41)))).thenReturn(new SaveResult(3, 41L));
		deleteEvent().andExpect(status().isOk())
				.andExpect(jsonPath("$.eventId").value(41))
				.andExpect(jsonPath("$.version").value(3));
		verify(store).saveMonth(MONTH, 2, List.of(new DeleteEvent(41)));
		verifyNoMoreInteractions(store);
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
		verifyNoInteractions(store);
	}

	@Test
	void neverDeletesWhenVersionCheckFails() throws Exception {
		when(store.saveMonth(MONTH, 2, List.of(new DeleteEvent(41))))
				.thenThrow(new ApiException(ErrorCode.PLAN_REQUIRED))
				.thenThrow(new ApiException(ErrorCode.STALE_VERSION));
		deleteEvent().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		deleteEvent().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"))
				.andExpect(jsonPath("$.field").value("X-Plan-Version"));
	}

	@Test
	void distinguishesMissingEventAndDatabaseFailureOnDelete() throws Exception {
		when(store.saveMonth(MONTH, 2, List.of(new DeleteEvent(41))))
				.thenThrow(new ApiException(ErrorCode.NOT_FOUND))
				.thenThrow(new ApiException(ErrorCode.SAVE_FAILED));
		deleteEvent().andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
				.andExpect(jsonPath("$.field").value("eventId"));
		deleteEvent().andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"));
	}

	@Test
	void updateReturnsTheSameIdAndAppliesOnlyTheAdditionalCost() throws Exception {
		givenEvent(null);
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenReturn(new SaveResult(3, 41L));
		var body = UPDATE.replace("100000", "120000").replace("NONE", "CUT_CAFE");
		update("41", body).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3))
				.andExpect(jsonPath("$.eventId").value(41));
		verify(store).loadMonth(MONTH);
		verify(store).saveMonth(MONTH, 2, List.of(
				new UpdateEvent(41, "크리스마스 저녁", DATE.plusDays(1), 120_000),
				new ChangeBudget(CAFE, -20_000), new AddEventCut(41L, CAFE, 20_000)));
		verifyNoMoreInteractions(store);
	}

	@Test
	void rejectsWrongIdOrInapplicableOptionsBeforeWriting() throws Exception {
		givenEvent(null);
		update("42", UPDATE).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		update("41", UPDATE.replace("100000", "120000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		update("41", UPDATE.replace("NONE", "CUT_SHOPPING")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@ParameterizedTest
	@ValueSource(longs = {0, 90_000, 120_000})
	void settledEventOnlyAllowsMetadataChangesEvenIfOverBudget(long actual) throws Exception {
		givenEvent(actual);
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenReturn(new SaveResult(3, 41L));
		update("41", UPDATE).andExpect(status().isOk()).andExpect(jsonPath("$.eventId").value(41));
		update("41", UPDATE.replace("100000", "120000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SETTLED_EVENT"))
				.andExpect(jsonPath("$.field").value("expectedAmount"));
		update("41", UPDATE.replace("NONE", "CUT_CAFE")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(store).saveMonth(MONTH, 2, List.of(new UpdateEvent(41, "크리스마스 저녁", DATE.plusDays(1), 100_000)));
		verify(store, times(3)).loadMonth(MONTH);
		verifyNoMoreInteractions(store);
	}

	@Test
	void staleUpdateMakesNoEventChanges() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(3, plan, List.of(), List.of(), List.of()));
		update("41", UPDATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", "-1", "1.5", "abc", "9223372036854775808"})
	void requiresPositiveEventId(String id) throws Exception {
		update(id, UPDATE).andExpect(status().is(422)).andExpect(jsonPath("$.field").value("eventId"));
		verifyNoInteractions(store);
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
		verifyNoInteractions(store);
	}

	@Test
	void acceptsExactlyOneHundredCodePointsAndRejectsOneMore() throws Exception {
		givenEvent(null);
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenReturn(new SaveResult(3, 41L));
		String title = "가".repeat(98) + " 🎓";
		update("41", UPDATE.replace("크리스마스 저녁", title + "나")).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_FIELD"))
				.andExpect(jsonPath("$.field").value("title"));
		verifyNoInteractions(store);
		update("41", UPDATE.replace("크리스마스 저녁", title)).andExpect(status().isOk());
		verify(store).saveMonth(MONTH, 2, List.of(new UpdateEvent(41, title, DATE.plusDays(1), 100_000)));
	}

	@Test
	void createsEventWithTrimmedTitleAndUsesServerCalculatedCut() throws Exception {
		givenExpenses();
		when(store.saveMonth(eq(MONTH), eq(1L), anyList())).thenReturn(new SaveResult(2, 41L));
		create(CREATE).andExpect(status().isCreated())
				.andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.eventId").value(41));
		verify(store).loadMonth(MONTH);
		verify(store).saveMonth(MONTH, 1, List.of(
				new AddEvent("크리스마스 약속", DATE, 120_000),
				new ChangeBudget(CAFE, -20_000), new AddEventCut(null, CAFE, 20_000)));
		verifyNoMoreInteractions(store);
	}

	@Test
	void recomputesOptionsFromExpensesAtSaveTime() throws Exception {
		givenExpenses(new Expense(8, DATE, CAFE, 40_001, "카페"));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@ParameterizedTest
	@ValueSource(strings = {"NONE", "CUT_HOBBY", "CUT_TRANSIT", "USE_AVAILABLE", "UNKNOWN"})
	void rejectsUnavailableOrInsufficientOptions(String code) throws Exception {
		givenExpenses();
		create(CREATE.replace("CUT_CAFE", code)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"))
				.andExpect(jsonPath("$.field").value("optionCode"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void rejectsUnnecessaryAdjustmentIncludingAnAlreadyLoweredAmount() throws Exception {
		givenExpenses();
		var within = CREATE.replace("120000", "100000");
		create(within).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		create(within.replace("CUT_CAFE", "LOWER_EXPECTED")).andExpect(status().isConflict());
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void distinguishesMissingPlanAndStaleVersion() throws Exception {
		when(store.loadMonth(MONTH))
				.thenReturn(new MonthSnapshot(0, null, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(2, plan, List.of(), List.of(), List.of()));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		create(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void reportsStorageErrorsWithoutExposingSql() throws Exception {
		givenExpenses();
		when(store.saveMonth(eq(MONTH), eq(1L), anyList())).thenThrow(new ApiException(ErrorCode.SAVE_FAILED));
		create(CREATE).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"))
				.andExpect(jsonPath("$.message").value("예산 조정에 실패했습니다. 다시 시도해 주세요."));
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "\"120000\"", "1000000000001", "9223372036854775807", "9223372036854775808"})
	void rejectsInvalidAmounts(String amount) throws Exception {
		create(CREATE.replace("120000", amount)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
		verifyNoInteractions(store);
	}

	@Test
	void rejectsMissingFieldsAndClientSuppliedChanges() throws Exception {
		for (String body : List.of("{}", CREATE.replace("크리스마스 약속", ""), CREATE.replace("크리스마스 약속", "가".repeat(101)),
				CREATE.replace("CUT_CAFE", " "), CREATE.replace(",\"optionCode\":\"CUT_CAFE\"", ""),
				CREATE.replace("}", ",\"budgetDelta\":{\"CAFE\":-1}}"), CREATE.replace("}", ",\"actualAmount\":0}"),
				CREATE.replace("}", ",\"eventId\":41}"), CREATE.replace("}", ",\"action\":\"CREATE\"}"))) {
			create(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		}
		verifyNoInteractions(store);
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
		verifyNoInteractions(store);
	}
}
