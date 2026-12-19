package com.example.demo.budget.adjustment;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Expense;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange.ChangeBudget;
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

import static com.example.demo.budget.Category.*;
import static org.assertj.core.api.Assertions.assertThat;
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
	private MonthStore store;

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
		when(store.loadMonth(MONTH)).thenReturn(new MonthSnapshot(3, plan, expenses, List.of(), List.of()));
		when(store.saveMonth(eq(MONTH), eq(3L), anyList())).thenReturn(new SaveResult(4, null));
	}

	private ResultActions apply(String body) throws Exception {
		return mvc.perform(post(PATH, MONTH).header("X-Plan-Version", 3)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void cutFoodMovesOnlyTheExcessAndReturnsOneNewVersion() throws Exception {
		spending(70_000, 150_000);
		apply(CUT).andExpect(status().isOk()).andExpect(content().json("{\"version\":4}"));
		verify(store).loadMonth(MONTH);
		verifyTransfer(10_000);
		verifyNoMoreInteractions(store);
	}

	@Test
	void useAvailableChangesOnlyTheOverspentBudget() throws Exception {
		spending(70_000, 150_000);
		apply("""
				{"category":"CAFE","optionCode":"USE_AVAILABLE"}
				""").andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
		verify(store).loadMonth(MONTH);
		verify(store).saveMonth(MONTH, 3, List.of(new ChangeBudget(CAFE, 10_000)));
		verifyNoMoreInteractions(store);
	}

	@Test
	void recomputesExcessFromTheLatestExpenses() throws Exception {
		spending(78_000, 150_000);
		apply(CUT).andExpect(status().isOk());
		verifyTransfer(18_000);
	}

	private void verifyTransfer(long amount) {
		verify(store).saveMonth(eq(MONTH), eq(3L), assertArg(changes -> assertThat(changes)
				.containsExactlyInAnyOrder(new ChangeBudget(FOOD, -amount), new ChangeBudget(CAFE, amount))));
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
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void versionConflictAndMissingPlanAreDistinct() throws Exception {
		when(store.loadMonth(MONTH))
				.thenReturn(new MonthSnapshot(4, plan, List.of(), List.of(), List.of()))
				.thenReturn(new MonthSnapshot(0, null, List.of(), List.of(), List.of()));
		apply(CUT).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		apply(CUT).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
		verify(store, never()).saveMonth(anyString(), anyLong(), anyList());
	}

	@Test
	void reportsDatabaseFailureWithoutReturningInternalDetails() throws Exception {
		spending(70_000, 150_000);
		when(store.saveMonth(eq(MONTH), eq(3L), anyList())).thenThrow(new ApiException(ErrorCode.SAVE_FAILED));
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
		verifyNoInteractions(store);
	}

	@ParameterizedTest
	@ValueSource(strings = {"-1", "1.1", "9223372036854775808", "abc"})
	void rejectsInvalidVersion(String value) throws Exception {
		mvc.perform(post(PATH, MONTH).header("X-Plan-Version", value).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		verifyNoInteractions(store);
	}

	@Test
	void rejectsMissingHeaderMalformedBodyAndInvalidMonthBeforeStorage() throws Exception {
		mvc.perform(post(PATH, MONTH).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("X-Plan-Version"));
		apply("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		mvc.perform(post(PATH, "2026-13").header("X-Plan-Version", 3).contentType(MediaType.APPLICATION_JSON).content(CUT))
				.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_DATE"));
		verifyNoInteractions(store);
	}
}
