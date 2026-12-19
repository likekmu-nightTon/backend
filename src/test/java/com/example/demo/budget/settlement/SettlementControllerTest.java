package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Event;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.persistence.AdjustmentRepository;
import com.example.demo.budget.web.AdjustmentException;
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
import static com.example.demo.budget.Category.FOOD;
import static com.example.demo.budget.web.AdjustmentException.Code.PLAN_REQUIRED;
import static com.example.demo.budget.web.AdjustmentException.Code.STALE_VERSION;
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
	private AdjustmentRepository adjustments;

	@MockitoBean
	private SettlementRepository settlements;

	private ResultActions settle(String body) throws Exception {
		return mvc.perform(put(PATH, MONTH, 41).header("X-Plan-Version", 2)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private MonthSnapshot snapshot(Long actualAmount) throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			var plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
			var event = new Event(41, "약속", LocalDate.of(2026, 12, 24), 120_000, actualAmount);
			return new MonthSnapshot(3, plan, List.of(), List.of(event), List.of());
		}
	}

	@Test
	void limitsSavingToTheAmountAvailableInTheLockedPlan() throws Exception {
		// 예상보다 3만 원 적게 썼지만 최신 계획에는 1만 원만 남아 있다.
		when(adjustments.loadForAdjustment(MONTH, 2)).thenReturn(snapshot(null));
		settle(SAVE).andExpect(status().isOk()).andExpect(content().json("""
				{"version":3,"eventId":41,"status":"SETTLED","actualAmount":90000}
				"""));
		verify(settlements).updateActualAmount(MONTH, 41, 90_000);
		verify(adjustments).updateMonthlySaving(MONTH, 110_000);
		verifyNoMoreInteractions(settlements);
	}

	@Test
	void appliesOnlyTheRemainingShortfallWhenCorrectingAnOverrun() throws Exception {
		// 이 계획에는 일정 반영 전 10만 원이 남아 있어, 13만 원으로 정정하면 3만 원이 부족하다.
		when(adjustments.loadForAdjustment(MONTH, 2)).thenReturn(snapshot(160_000L));
		settle("{\"actualAmount\":130000,\"optionCode\":\"CUT_CAFE_FOOD\"}")
				.andExpect(status().isOk()).andExpect(jsonPath("$.actualAmount").value(130_000));
		verify(settlements).updateActualAmount(MONTH, 41, 130_000);
		verify(adjustments).updateBudget(MONTH, CAFE, 50_000);
		verify(adjustments).updateBudget(MONTH, FOOD, 210_000);
	}

	@Test
	void rejectsCuttingAgainWhenTheSettledAmountIsUnchangedDespiteAShortfall() throws Exception {
		when(adjustments.loadForAdjustment(MONTH, 2)).thenReturn(snapshot(150_000L));
		settle("{\"actualAmount\":150000,\"optionCode\":\"CUT_CAFE_FOOD\"}")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(adjustments).loadForAdjustment(MONTH, 2);
		verifyNoMoreInteractions(adjustments);
		verifyNoInteractions(settlements);
	}

	@Test
	void rejectsRepeatedAllocationOrAnOptionNotOfferedForThisEvent() throws Exception {
		when(adjustments.loadForAdjustment(MONTH, 2)).thenReturn(snapshot(90_000L), snapshot(null));
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_OPTION"))
				.andExpect(jsonPath("$.field").value("optionCode"));
		settle(SAVE.replace("ADD_SAVING", "RESTORE_CAFE")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"));
		verify(adjustments, times(2)).loadForAdjustment(MONTH, 2);
		verifyNoMoreInteractions(adjustments);
		verifyNoInteractions(settlements);
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.5", "\"0\"", "false", "9223372036854775808"})
	void rejectsInvalidAmountsBeforeSaving(String amount) throws Exception {
		settle(SAVE.replace("90000", amount)).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT")).andExpect(jsonPath("$.field").value("actualAmount"));
		verifyNoInteractions(adjustments, settlements);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"optionCode\":\"NONE\"}", "{\"actualAmount\":null,\"optionCode\":\"NONE\"}",
			"{\"actualAmount\":0}", "{\"actualAmount\":1,\"optionCode\":\" \"}", "{\"actualAmount\":1,\"optionCode\":1}",
			"{\"actualAmount\":1,\"optionCode\":\"ADD_SAVING\",\"savingDelta\":9999}",
			"{\"actualAmount\":1,\"optionCode\":\"NONE\",\"budgetDelta\":{}}"})
	void rejectsMissingFieldsAndClientSuppliedDeltas(String body) throws Exception {
		settle(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		verifyNoInteractions(adjustments, settlements);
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
		verifyNoInteractions(adjustments, settlements);
	}

	@Test
	void distinguishesMissingPlanStaleVersionAndMissingEvent() throws Exception {
		var empty = new MonthSnapshot(3, snapshot(null).plan(), List.of(), List.of(), List.of());
		when(adjustments.loadForAdjustment(MONTH, 2))
				.thenThrow(new AdjustmentException(PLAN_REQUIRED, "계획 없음", null))
				.thenThrow(new AdjustmentException(STALE_VERSION, "이전 버전", "X-Plan-Version"))
				.thenReturn(empty);
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		settle(SAVE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		settle(SAVE).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		verifyNoInteractions(settlements);
	}

	@Test
	void reportsStorageFailureWithoutExposingDatabaseDetails() throws Exception {
		when(adjustments.loadForAdjustment(MONTH, 2)).thenReturn(snapshot(null));
		doThrow(new DataIntegrityViolationException("SQL failure")).when(adjustments).updateMonthlySaving(MONTH, 110_000);
		settle(SAVE).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("SAVE_FAILED"));
		verify(settlements).updateActualAmount(MONTH, 41, 90_000);
	}
}
