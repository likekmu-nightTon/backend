package com.example.demo.budget.event;

import com.example.demo.Fixtures;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.month.MonthStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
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

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventPreviewController.class)
@Import({EventPreviewService.class, EventSimulator.class, MonthlyCalculator.class})
class EventPreviewControllerTest {

	private static final String PATH = "/api/v1/months/{month}/events/preview";
	private static final String MONTH = "2026-12";
	private static final String CREATE = """
			{"action":"CREATE","title":"약속","date":"2026-12-24","expectedAmount":120000}
			""";
	private static final String UPDATE = """
			{"action":"UPDATE","eventId":41,"title":"저녁","date":"2026-12-25","expectedAmount":80000}
			""";
	private static final String DELETE = """
			{"action":"DELETE","eventId":41}
			""";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private MonthStore store;

	private MonthSnapshot month;

	@BeforeEach
	void loadMonth() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			month = JsonMapper.builder().build().readValue(input, MonthSnapshot.class);
		}
	}

	private ResultActions preview(String body) throws Exception {
		return mvc.perform(post(PATH, MONTH).header("X-Plan-Version", 1)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void createReturnsPreviewAndOptionFieldsWithoutSaving() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(month);
		preview(CREATE).andExpect(status().isOk()).andExpect(content().json("""
				{"version":1,"status":"OVER_BUDGET","availableBefore":100000,
				 "availableBeforeAdjustment":-20000,"shortfall":20000,
				 "options":[
				    {"code":"LOWER_EXPECTED","expectedDelta":-20000},
				    {"code":"CUT_FOOD"},{"code":"CUT_SUBSCRIPTION"},{"code":"CUT_SHOPPING"},
				    {"code":"CUT_CAFE","label":"카페 방문 4회 줄이기","budgetDelta":{"CAFE":-20000},
				     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
				    {"code":"REDUCE_SAVING","savingDelta":-20000,"projectedRateAfter":56}]}
				"""));
		verify(store).loadMonth(MONTH);
		verifyNoMoreInteractions(store);
	}

	@Test
	void updateAndDeleteAcceptOnlyTheFieldsForTheirAction() throws Exception {
		var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 100_000, null);
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(1, month.plan(), List.of(), List.of(event), List.of()));
		preview(UPDATE).andExpect(status().isOk()).andExpect(jsonPath("$.availableBefore").value(0))
				.andExpect(jsonPath("$.availableBeforeAdjustment").value(20_000));
		preview(DELETE).andExpect(status().isOk()).andExpect(jsonPath("$.availableBeforeAdjustment").value(100_000))
				.andExpect(jsonPath("$.options").isEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.2", "\"100\"", "true", "1000000000001", "9223372036854775807", "9223372036854775808"})
	void rejectsInvalidAmounts(String amount) throws Exception {
		preview(CREATE.replace("120000", amount)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT"))
				.andExpect(jsonPath("$.field").value("expectedAmount"));
		verifyNoInteractions(store);
	}

	@ParameterizedTest
	@FieldSource("com.example.demo.Fixtures#BLANK_NAMES_JSON")
	void rejectsBlankTitlesBeforePreviewingCreateOrUpdate(String title) throws Exception {
		for (String body : List.of(CREATE.replace("약속", title), UPDATE.replace("저녁", title))) {
			preview(body).andExpect(status().is(422))
					.andExpect(jsonPath("$.code").value("INVALID_FIELD"))
					.andExpect(jsonPath("$.field").value("title"));
		}
		verifyNoInteractions(store);
	}

	@Test
	void previewsKoreanTitlesWithJoinedEmojiUpToOneHundredCodePoints() throws Exception {
		var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 100_000, null);
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(1, month.plan(), List.of(), List.of(event), List.of()));
		preview(CREATE.replace("약속", "가족 여행 👨‍👩‍👧‍👦")).andExpect(status().isOk());
		preview(UPDATE.replace("저녁", Fixtures.NAME_100_CODE_POINTS)).andExpect(status().isOk());
		preview(UPDATE.replace("저녁", Fixtures.NAME_100_CODE_POINTS + "가")).andExpect(status().is(422))
				.andExpect(jsonPath("$.field").value("title"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"2026-11-30", "2026-12-32", "2026-12-1", "2026-12-01T00:00:00"})
	void rejectsInvalidAndCrossMonthDates(String date) throws Exception {
		preview(CREATE.replace("2026-12-24", date)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_DATE")).andExpect(jsonPath("$.field").value("date"));
		verifyNoInteractions(store);
	}

	@Test
	void rejectsMissingUnexpectedOrInvalidFields() throws Exception {
		for (String body : List.of("{}", CREATE.replace("CREATE", "OTHER"), CREATE.replace("약속", "  "),
				CREATE.replace("약속", "가".repeat(101)), CREATE.replace("}", ",\"category\":\"BAD\"}"),
				CREATE.replace("CREATE", "UPDATE"), UPDATE.replace("UPDATE", "CREATE"),
				DELETE.replace("41", "0"), DELETE.replace("41", "\"41\""),
				DELETE.replace("}", ",\"expectedAmount\":0}"), CREATE.replace("}", ",\"optionCode\":\"CUT_CAFE\"}"))) {
			preview(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		}
		verifyNoInteractions(store);
	}

	@Test
	void checksVersionMonthAndJsonBeforeLoading() throws Exception {
		mvc.perform(post(PATH, MONTH).contentType(MediaType.APPLICATION_JSON).content(CREATE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		mvc.perform(post(PATH, MONTH).header("X-Plan-Version", "-1").contentType(MediaType.APPLICATION_JSON).content(CREATE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(post(PATH, "2026-13").header("X-Plan-Version", 1).contentType(MediaType.APPLICATION_JSON).content(CREATE))
				.andExpect(status().is(422)).andExpect(jsonPath("$.field").value("month"));
		preview("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		verifyNoInteractions(store);
	}

	@Test
	void distinguishesMissingPlanStaleVersionAndUnknownEvent() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(0, null, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(2, month.plan(), List.of(), List.of(), List.of()))
				.thenReturn(month);
		preview(CREATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		preview(UPDATE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		preview(UPDATE).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		preview(DELETE).andExpect(status().isNotFound()).andExpect(jsonPath("$.field").value("eventId"));
	}

	@Test
	void evenZeroSettlementsLockTheExpectedAmount() throws Exception {
		var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 80_000, 0L);
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(1, month.plan(), List.of(), List.of(event), List.of()));
		preview(UPDATE).andExpect(status().isOk()).andExpect(jsonPath("$.availableBeforeAdjustment").value(100_000));
		preview(UPDATE.replace("80000", "90000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SETTLED_EVENT"));
	}
}
