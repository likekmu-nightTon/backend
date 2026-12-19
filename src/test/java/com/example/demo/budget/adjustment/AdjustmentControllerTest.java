package com.example.demo.budget.adjustment;

import com.example.demo.budget.MonthSnapshot;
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

import static com.example.demo.budget.Category.*;
import static com.example.demo.budget.web.AdjustmentException.Code.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdjustmentController.class)
@Import({AdjustmentService.class, MonthlyCalculator.class})
class AdjustmentControllerTest {

	private static final String PATH = "/api/v1/months/{month}/adjustments";
	private static final String MONTH = "2026-12";
	private static final String CUT = """
			{"category":"CAFE","optionCode":"CUT_FOOD"}
			""";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AdjustmentRepository repository;

	private MonthSnapshot.Plan plan;

	@BeforeEach
	void loadPlan() throws Exception {
		try (var input = getClass().getResourceAsStream("/budget/month-snapshot.json")) {
			plan = JsonMapper.builder().build().readValue(input, MonthSnapshot.class).plan();
		}
	}

	private void spending(long cafe, long food) {
		var date = LocalDate.of(2026, 12, 19);
		var expenses = List.of(new Expense(1, date, CAFE, cafe, "카페"), new Expense(2, date, FOOD, food, "식비"));
		when(repository.loadForAdjustment(MONTH, 3))
				.thenReturn(new MonthSnapshot(4, plan, expenses, List.of(), List.of()));
	}

	private ResultActions apply(String body) throws Exception {
		return mvc.perform(post(PATH, MONTH).header("X-Plan-Version", 3)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void cutFoodMovesOnlyTheExcessAndReturnsOneNewVersion() throws Exception {
		spending(70_000, 150_000);
		apply(CUT).andExpect(status().isOk()).andExpect(content().json("{\"version\":4}"));
		verify(repository).loadForAdjustment(MONTH, 3);
		verify(repository).updateBudget(MONTH, FOOD, 220_000);
		verify(repository).updateBudget(MONTH, CAFE, 70_000);
		verifyNoMoreInteractions(repository);
	}

	@Test
	void useAvailableChangesOnlyTheOverspentBudget() throws Exception {
		spending(70_000, 150_000);
		apply("""
				{"category":"CAFE","optionCode":"USE_AVAILABLE"}
				""").andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
		verify(repository).loadForAdjustment(MONTH, 3);
		verify(repository).updateBudget(MONTH, CAFE, 70_000);
		verifyNoMoreInteractions(repository);
	}

	@Test
	void recomputesExcessFromTheLatestExpenses() throws Exception {
		spending(78_000, 150_000);
		apply(CUT).andExpect(status().isOk());
		verify(repository).updateBudget(MONTH, FOOD, 212_000);
		verify(repository).updateBudget(MONTH, CAFE, 78_000);
	}

	@Test
	void rejectsAChoiceAfterTheSourceBudgetHasBeenSpent() throws Exception {
		spending(70_000, 220_001);
		expectInvalidOption(CUT);
	}

	@Test
	void rejectsAChoiceAfterTheWarningIsResolved() throws Exception {
		spending(60_000, 150_000);
		expectInvalidOption(CUT);
	}

	@ParameterizedTest
	@ValueSource(strings = {"CUT_CAFE", "CUT_TRANSIT", "CUT_HOBBY", "UNKNOWN"})
	void rejectsOptionsNotOfferedForThisCategory(String option) throws Exception {
		spending(70_000, 150_000);
		expectInvalidOption(CUT.replace("CUT_FOOD", option));
	}

	private void expectInvalidOption(String body) throws Exception {
		apply(body).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_OPTION"))
				.andExpect(jsonPath("$.field").value("optionCode"));
		verify(repository, never()).updateBudget(anyString(), any(), anyLong());
	}

	@Test
	void versionConflictAndMissingPlanAreDistinct() throws Exception {
		when(repository.loadForAdjustment(MONTH, 3))
				.thenThrow(new AdjustmentException(STALE_VERSION, "버전 충돌", "X-Plan-Version"))
				.thenThrow(new AdjustmentException(PLAN_REQUIRED, "계획 없음", null));
		apply(CUT).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		apply(CUT).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		verify(repository, never()).updateBudget(anyString(), any(), anyLong());
	}

	@Test
	void reportsDatabaseFailureWithoutReturningInternalDetails() throws Exception {
		spending(70_000, 150_000);
		doThrow(new DataIntegrityViolationException("SQL")).when(repository).updateBudget(MONTH, CAFE, 70_000);
		apply(CUT).andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.code").value("SAVE_FAILED"))
				.andExpect(jsonPath("$.message").value("예산 조정에 실패했습니다. 다시 시도해 주세요."));
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"category\":\"CAFE\"}", "{\"category\":\"OTHER\",\"optionCode\":\"CUT_FOOD\"}",
			"{\"category\":\"CAFE\",\"optionCode\":\" \"}", "{\"category\":null,\"optionCode\":\"CUT_FOOD\"}",
			"{\"category\":\"CAFE\",\"optionCode\":\"CUT_FOOD\",\"budgetDelta\":{\"CAFE\":90000}}"})
	void rejectsInvalidFieldsAndClientSpecifiedAmounts(String body) throws Exception {
		apply(body).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
		verifyNoInteractions(repository);
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.1", "9223372036854775808", "abc"})
	void rejectsInvalidVersion(String value) throws Exception {
		mvc.perform(post(PATH, MONTH).header("X-Plan-Version", value).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		verifyNoInteractions(repository);
	}

	@Test
	void rejectsMissingHeaderMalformedBodyAndInvalidMonthBeforeStorage() throws Exception {
		mvc.perform(post(PATH, MONTH).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		apply("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(post(PATH, "2026-13").header("X-Plan-Version", 3).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_DATE"));
		verifyNoInteractions(repository);
	}
}
