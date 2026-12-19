package com.example.demo.budget;

import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.Option;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static com.example.demo.budget.AdjustmentException.Code.INVALID_OPTION;

@Service
public class EventService {

	private final AdjustmentRepository adjustments;
	private final EventRepository events;
	private final EventSimulator simulator;

	public EventService(AdjustmentRepository adjustments, EventRepository events, EventSimulator simulator) {
		this.adjustments = adjustments;
		this.events = events;
		this.simulator = simulator;
	}

	@Transactional
	public EventResponse create(String month, long expectedVersion, EventCreateRequest request) {
		// 월 행을 잠근 뒤 최신 상태에서 선택지를 다시 계산한다. 실패하면 버전 증가도 함께 롤백된다.
		MonthSnapshot snapshot = adjustments.loadForAdjustment(month, expectedVersion);
		var preview = simulator.simulate(snapshot, request.toPreview());
		var selected = selectOption(preview, request.optionCode());

		// LOWER_EXPECTED도 원래 입력한 금액에 서버의 조정값을 한 번만 적용한다.
		long expected = Math.addExact(request.expectedAmount(), selected.map(Option::expectedDelta).orElse(0L));
		long eventId = events.insert(month, request.title(), request.date(), expected);
		selected.ifPresent(option -> applyOption(month, eventId, snapshot.plan(), option));
		return new EventResponse(snapshot.version(), eventId);
	}

	private static Optional<Option> selectOption(EventPreviewResponse preview, String code) {
		if (preview.shortfall() == 0 && "NONE".equals(code)) {
			return Optional.empty();
		}
		return Optional.of(preview.options().stream()
				.filter(option -> option.code().equals(code) && option.availableAfter() >= 0)
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(INVALID_OPTION,
						"현재 예산에서 적용할 수 없는 선택지입니다. 다시 미리보기해 주세요.", "optionCode")));
	}

	private void applyOption(String month, long eventId, Plan plan, Option option) {
		option.budgetDelta().forEach((category, delta) -> {
			long amount = Math.addExact(plan.budget().get(category), delta);
			adjustments.updateBudget(month, category, amount);
			events.insertCut(month, eventId, category, Math.negateExact(delta));
		});
		if (option.savingDelta() != 0) {
			long saving = Math.addExact(plan.goal().monthlySaving(), option.savingDelta());
			adjustments.updateMonthlySaving(month, saving);
		}
	}
}
