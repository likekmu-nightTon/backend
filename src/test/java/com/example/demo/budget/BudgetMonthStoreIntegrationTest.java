package com.example.demo.budget;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;
import com.example.demo.budget.event.EventSaveRequest;
import com.example.demo.budget.event.EventService;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

	@ParameterizedTest
	@FieldSource("com.example.demo.Fixtures#BLANK_NAMES_JSON")
	void blankEventTitlesLeaveTheWholeMonthAndVersionUnchanged(String title) throws Exception {
		var before = store.loadMonth(MONTH);
		var body = """
				{"title":"%s","date":"2026-12-24","expectedAmount":0,"optionCode":"NONE"}
				""".formatted(title);
		for (var request : List.of(post(BASE + "/events"), put(BASE + "/events/{id}", eventId))) {
			mvc.perform(request.header("X-Plan-Version", before.version())
							.contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_FIELD"))
					.andExpect(jsonPath("$.field").value("title"));
			assertThat(store.loadMonth(MONTH)).isEqualTo(before);
		}
	}

	@Test
	void createAndUpdateKeepSpacesAndJoinedEmojiInTitles() throws Exception {
		var body = """
				{"title":"%s","date":"2026-12-24","expectedAmount":0,"optionCode":"NONE"}
				""";
		String title = "가족 여행 👨‍👩‍👧‍👦";
		mvc.perform(post(BASE + "/events").header("X-Plan-Version", 2)
						.contentType(MediaType.APPLICATION_JSON).content(body.formatted(title)))
				.andExpect(status().isCreated());
		mvc.perform(put(BASE + "/events/{id}", eventId).header("X-Plan-Version", 3)
						.contentType(MediaType.APPLICATION_JSON).content(body.formatted(Fixtures.NAME_100_CODE_POINTS)))
				.andExpect(status().isOk());
		var after = store.loadMonth(MONTH);
		assertThat(after.version()).isEqualTo(4);
		assertThat(after.events()).extracting(MonthSnapshot.Event::title)
				.containsExactlyInAnyOrder(title, Fixtures.NAME_100_CODE_POINTS);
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
	void previewAndSettlementRejectExcessTotalWithoutWriting() throws Exception {
		store.saveMonth(MONTH, 2, List.of(new AddExpense(LocalDate.of(2026, 12, 19), CAFE, 1_000, "")));
		assertSettlementOverflow();
	}

	@ParameterizedTest
	@ValueSource(ints = {15, 27})
	void settlementLimitIsIndependentOfEventDate(int day) throws Exception {
		store.saveMonth(MONTH, 2, List.of(
				new UpdateEvent(eventId, "정산 대상", LocalDate.of(2026, 12, day), 10_000),
				new AddEvent("미정산", LocalDate.of(2026, 12, 24), 1)));
		assertSettlementOverflow();

		// 미정산 일정 1원을 포함해 정확히 1조 원이면 미리보기와 확정 모두 허용한다.
		var before = store.loadMonth(MONTH);
		var path = BASE + "/events/{id}/settlement";
		long actual = MoneyLimits.MAX_WON - 1;
		mvc.perform(post(path + "/preview", eventId).header("X-Plan-Version", before.version())
						.contentType(MediaType.APPLICATION_JSON).content("{\"actualAmount\":" + actual + "}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.actualAmount").value(actual));
		assertThat(store.loadMonth(MONTH)).isEqualTo(before);
		mvc.perform(put(path, eventId).header("X-Plan-Version", before.version()).contentType(MediaType.APPLICATION_JSON)
						.content("{\"actualAmount\":" + actual + ",\"optionCode\":\"NONE\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.version").value(before.version() + 1))
				.andExpect(jsonPath("$.actualAmount").value(actual));
		mvc.perform(get(BASE + "/home")).andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.eventCost").value(MoneyLimits.MAX_WON))
				.andExpect(jsonPath("$.summary.actualSpent").value(actual));
	}

	@Test
	void eventPreviewCreateAndUpdateKeepExpectedAmountOnOverflow() throws Exception {
		store.saveMonth(MONTH, 2, List.of(new AddEvent("미정산", LocalDate.of(2026, 12, 25), 1)));
		var preview = """
				{"action":"CREATE","title":"약속","date":"2026-12-24","expectedAmount":%d}
				""".formatted(MoneyLimits.MAX_WON);
		var save = """
				{"title":"약속","date":"2026-12-24","expectedAmount":%d,"optionCode":"NONE"}
				""".formatted(MoneyLimits.MAX_WON);
		assertAmountOverflow("expectedAmount", post(BASE + "/events/preview").content(preview),
				post(BASE + "/events").content(save), put(BASE + "/events/{id}", eventId).content(save));
	}

	@Test
	void expenseCreateAndUpdateKeepAmountOnOverflowWithASettlement() throws Exception {
		var expenseId = store.saveMonth(MONTH, 2, List.of(
				new AddExpense(LocalDate.of(2026, 12, 19), CAFE, 1, ""), new SettleEvent(eventId, 1))).targetId();
		var body = """
				{"date":"2026-12-19","category":"FOOD","amount":%d}
				""".formatted(MoneyLimits.MAX_WON);
		assertAmountOverflow("amount", post(BASE + "/expenses").content(body),
				put(BASE + "/expenses/{id}", expenseId).content(body));
	}

	private void assertSettlementOverflow() throws Exception {
		var path = BASE + "/events/{id}/settlement";
		var preview = post(path + "/preview", eventId).content("{\"actualAmount\":" + MoneyLimits.MAX_WON + "}");
		var confirm = put(path, eventId).content("{\"actualAmount\":" + MoneyLimits.MAX_WON + ",\"optionCode\":\"NONE\"}");
		assertAmountOverflow("actualAmount", preview, confirm);
	}

	private void assertAmountOverflow(String field, MockHttpServletRequestBuilder... requests) throws Exception {
		var before = store.loadMonth(MONTH);
		for (var request : requests) {
			mvc.perform(request.header("X-Plan-Version", before.version()).contentType(MediaType.APPLICATION_JSON))
					.andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INVALID_AMOUNT"))
					.andExpect(jsonPath("$.field").value(field));
			assertThat(store.loadMonth(MONTH)).isEqualTo(before);
		}
	}

	@Test
	void correctsLegacySettlementEvenWhenTheOldTotalExceedsLongRange() throws Exception {
		// #38 수정 전 DB에 남을 수 있던 상태를 재현한다.
		store.saveMonth(MONTH, 2, List.of(new AddExpense(LocalDate.of(2026, 12, 19), CAFE, 1_000, "")));
		jdbc.update("UPDATE events SET actual_amount = ? WHERE event_id = ?", Long.MAX_VALUE, eventId);
		var before = store.loadMonth(MONTH);
		mvc.perform(get(BASE + "/home")).andExpect(status().is(422))
				.andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));

		var path = BASE + "/events/{id}/settlement";
		mvc.perform(post(path + "/preview", eventId).header("X-Plan-Version", 3)
						.contentType(MediaType.APPLICATION_JSON).content("{\"actualAmount\":50000}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.availableBeforeAdjustment").value(70_000))
				.andExpect(jsonPath("$.availableBefore").value(120_000L - Long.MAX_VALUE));
		assertThat(store.loadMonth(MONTH)).isEqualTo(before);
		mvc.perform(put(path, eventId).header("X-Plan-Version", 3).contentType(MediaType.APPLICATION_JSON)
						.content("{\"actualAmount\":50000,\"optionCode\":\"NONE\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
		mvc.perform(get(BASE + "/home")).andExpect(status().isOk())
				.andExpect(jsonPath("$.summary.actualSpent").value(51_000))
				.andExpect(jsonPath("$.summary.available").value(70_000));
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
