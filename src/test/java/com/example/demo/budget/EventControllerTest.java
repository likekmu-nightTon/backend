package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Expense;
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

import static com.example.demo.budget.AdjustmentException.Code.*;
import static com.example.demo.budget.Category.CAFE;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

	@Test
	void createsEventWithTrimmedTitleAndUsesServerCalculatedCut() throws Exception {
		givenExpenses();
		when(events.insert(MONTH, "크리스마스 약속", DATE, 120_000)).thenReturn(41L);
		create(CREATE).andExpect(status().isCreated())
				.andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.eventId").value(41));
		verify(adjustments).loadForAdjustment(MONTH, 1);
		verify(events).insert(MONTH, "크리스마스 약속", DATE, 120_000);
		verify(adjustments).updateBudget(MONTH, CAFE, 40_000);
		verify(events).insertCut(MONTH, 41, CAFE, 20_000);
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
		doThrow(new DataIntegrityViolationException("SQL")).when(events).insertCut(MONTH, 41, CAFE, 20_000);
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
