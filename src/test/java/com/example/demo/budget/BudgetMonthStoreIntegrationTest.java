package com.example.demo.budget;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;
import com.example.demo.budget.event.EventSaveRequest;
import com.example.demo.budget.event.EventService;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static com.example.demo.budget.Category.CAFE;
import static com.example.demo.budget.Category.FOOD;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BudgetMonthStoreIntegrationTest extends DbTest {

	private static final String MONTH = "2026-12";
	private static final String BASE = "/api/v1/months/" + MONTH;

	@Autowired
	private MockMvc mvc;

	@Autowired
	private EventService events;

	@MockitoSpyBean
	private MonthStore store;

	private long eventId;

	@BeforeEach
	void createEventWithCafeCut() throws Exception {
		var plan = JsonMapper.builder().build().readValue(Fixtures.SAMPLE_PLAN, MonthSnapshot.Plan.class);
		store.saveMonth(MONTH, 0, List.of(new SavePlan(plan)));
		eventId = events.create(MONTH, 1,
				new EventSaveRequest("약속", LocalDate.of(2026, 12, 24), 120_000, "CUT_CAFE")).eventId();
	}

	@Test
	void onlyOneOfExpenseAndSettlementCanCommitTheSameVersion() throws Exception {
		// B08의 선택지 계산이 끝나고 두 요청이 모두 저장 직전에 도착하면 실제 MySQL 저장을 동시에 시작한다.
		var atSave = new CyclicBarrier(2);
		doAnswer(call -> {
			atSave.await(10, SECONDS);
			return call.callRealMethod();
		}).when(store).saveMonth(eq(MONTH), eq(2L), anyList());

		try (var executor = Executors.newFixedThreadPool(2)) {
			var expense = executor.submit(() -> mvc.perform(post(BASE + "/expenses")
					.header("X-Plan-Version", 2).contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"date":"2026-12-19","category":"CAFE","amount":5000}
							""")));
			var settlement = executor.submit(() -> mvc.perform(put(BASE + "/events/{id}/settlement", eventId)
					.header("X-Plan-Version", 2).contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"actualAmount":90000,"optionCode":"ADD_SAVING"}
							""")));

			var a05 = expense.get(20, SECONDS);
			var b08 = settlement.get(20, SECONDS);
			boolean expenseSaved = a05.andReturn().getResponse().getStatus() == 201;
			(expenseSaved ? a05 : b08).andExpect(status().is(expenseSaved ? 201 : 200))
					.andExpect(jsonPath("$.version").value(3));
			(expenseSaved ? b08 : a05).andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("STALE_VERSION"));

			var after = store.loadMonth(MONTH);
			assertThat(after.version()).isEqualTo(3);
			assertThat(after.expenses()).hasSize(expenseSaved ? 1 : 0);
			assertThat(after.events().getFirst().actualAmount()).isEqualTo(expenseSaved ? null : 90_000L);
			assertThat(after.plan().goal().monthlySaving()).isEqualTo(expenseSaved ? 100_000 : 130_000);
		}
	}

	@Test
	void failedBudgetChangeRollsBackSettlementSavingsRestorationAndVersion() {
		var before = store.loadMonth(MONTH);
		// 마지막 변경에서 식비를 음수로 만들어 MySQL 제약 조건 위반을 발생시킨다.
		assertThatThrownBy(() -> store.saveMonth(MONTH, 2, List.of(
				new SettleEvent(eventId, 90_000),
				new ChangeMonthlySaving(10_000),
				new ChangeBudget(CAFE, 20_000),
				new RestoreEventCut(eventId, CAFE, 20_000),
				new ChangeBudget(FOOD, -230_001))))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.SAVE_FAILED));
		assertThat(store.loadMonth(MONTH)).isEqualTo(before);
	}
}
