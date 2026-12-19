package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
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
import static com.example.demo.budget.Category.FOOD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SettlementController.class)
@Import({SettlementService.class, SettlementSimulator.class, MonthlyCalculator.class})
class SettlementControllerTest {

	private static final String PATH = "/api/v1/months/{month}/events/{id}/settlement";
	private static final String MONTH = "2026-12";
	private static final String SAVE = "{\"actualAmount\":90000,\"optionCode\":\"ADD_SAVING\"}";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private MonthStore store;

	private ResultActions settle(String body) throws Exception {
		return mvc.perform(put(PATH, MONTH, 41).header("X-Plan-Version", 2)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private MonthSnapshot snapshot(Long actualAmount) throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
			var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 120_000, actualAmount);
			return new MonthSnapshot(2, plan, List.of(), List.of(event), List.of());
		}
	}

	@Test
	void limitsSavingToTheAmountAvailableInTheCurrentPlan() throws Exception {
		// 예상보다 3만 원 적게 썼지만 최신 계획에는 1만 원만 남아 있다.
		when(store.loadMonth(MONTH)).thenReturn(snapshot(null));
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenReturn(new SaveResult(3, 41L));
		settle(SAVE).andExpect(status().isOk()).andExpect(content().json("""
				{"version":3,"eventId":41,"status":"SETTLED","actualAmount":90000}
				"""));
		verify(store).saveMonth(MONTH, 2, List.of(new SettleEvent(41, 90_000), new ChangeMonthlySaving(10_000)));
	}

	@Test
	void appliesOnlyTheRemainingShortfallWhenCorrectingAnOverrun() throws Exception {
		// 이 계획에는 일정 반영 전 10만 원이 남아 있어, 13만 원으로 정정하면 3만 원이 부족하다.
		when(store.loadMonth(MONTH)).thenReturn(snapshot(160_000L));
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenReturn(new SaveResult(3, 41L));
		settle("{\"actualAmount\":130000,\"optionCode\":\"CUT_CAFE_FOOD\"}")
				.andExpect(status().isOk()).andExpect(jsonPath("$.actualAmount").value(130_000));
		verify(store).saveMonth(eq(MONTH), eq(2L), assertArg(changes -> assertThat(changes)
				.containsExactlyInAnyOrder(new SettleEvent(41, 130_000),
						new ChangeBudget(CAFE, -10_000), new ChangeBudget(FOOD, -20_000))));
	}

	@Test
	void rejectsCuttingAgainWhenTheSettledAmountIsUnchangedDespiteAShortfall() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(snapshot(150_000L));
		settle("{\"actualAmount\":150000,\"optionCode\":\"CUT_CAFE_FOOD\"}")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(store).loadMonth(MONTH);
		verifyNoMoreInteractions(store);
	}

	@Test
	void rejectsRepeatedAllocationOrAnOptionNotOfferedForThisEvent() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(snapshot(90_000L), snapshot(null));
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"))
				.andExpect(jsonPath("$.field").value("optionCode"));
		settle(SAVE.replace("ADD_SAVING", "RESTORE_CAFE")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(store, times(2)).loadMonth(MONTH);
		verifyNoMoreInteractions(store);
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "\"0\"", "false", "1000000000001", "9223372036854775807", "9223372036854775808"})
	void rejectsInvalidAmountsBeforeSaving(String amount) throws Exception {
		settle(SAVE.replace("90000", amount)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT")).andExpect(jsonPath("$.field").value("actualAmount"));
		verifyNoInteractions(store);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"optionCode\":\"NONE\"}", "{\"actualAmount\":null,\"optionCode\":\"NONE\"}",
			"{\"actualAmount\":0}", "{\"actualAmount\":1,\"optionCode\":\" \"}", "{\"actualAmount\":1,\"optionCode\":1}",
			"{\"actualAmount\":1,\"optionCode\":\"ADD_SAVING\",\"savingDelta\":9999}",
			"{\"actualAmount\":1,\"optionCode\":\"NONE\",\"budgetDelta\":{}}"})
	void rejectsMissingFieldsAndClientSuppliedDeltas(String body) throws Exception {
		settle(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		verifyNoInteractions(store);
	}

	@Test
	void rejectsBadHeadersPathsAndJson() throws Exception {
		mvc.perform(put(PATH, MONTH, 41).contentType(MediaType.APPLICATION_JSON).content(SAVE))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		mvc.perform(put(PATH, "2026-13", 41).header("X-Plan-Version", 2)
						.contentType(MediaType.APPLICATION_JSON).content(SAVE))
				.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_DATE"));
		mvc.perform(put(PATH, MONTH, 0).header("X-Plan-Version", 2).contentType(MediaType.APPLICATION_JSON).content(SAVE))
				.andExpect(status().is(422)).andExpect(jsonPath("$.field").value("eventId"));
		settle("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		verifyNoInteractions(store);
	}

	@Test
	void distinguishesMissingPlanStaleVersionAndMissingEvent() throws Exception {
		var plan = snapshot(null).plan();
		when(store.loadMonth(MONTH))
				.thenReturn(new MonthSnapshot(0, null, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(3, plan, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(2, plan, List.of(), List.of(), List.of()));
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		settle(SAVE).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void reportsStorageFailureWithoutExposingDatabaseDetails() throws Exception {
		when(store.loadMonth(MONTH)).thenReturn(snapshot(null));
		when(store.saveMonth(eq(MONTH), eq(2L), anyList())).thenThrow(new ApiException(ErrorCode.SAVE_FAILED));
		settle(SAVE).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"));
		verify(store).saveMonth(MONTH, 2, List.of(new SettleEvent(41, 90_000), new ChangeMonthlySaving(10_000)));
	}
}
