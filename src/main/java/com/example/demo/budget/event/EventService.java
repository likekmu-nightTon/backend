package com.example.demo.budget.event;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.persistence.AdjustmentRepository;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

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
	public EventResponse create(String month, long expectedVersion, EventSaveRequest request) {
		return save(month, expectedVersion, null, request);
	}

	@Transactional
	public EventResponse update(String month, long expectedVersion, long eventId, EventSaveRequest request) {
		return save(month, expectedVersion, eventId, request);
	}

	@Transactional
	public EventResponse delete(String month, long expectedVersion, long eventId) {
		long version = adjustments.advanceVersion(month, expectedVersion);
		events.delete(month, eventId);
		return new EventResponse(version, eventId);
	}

	private EventResponse save(String month, long expectedVersion, Long eventId, EventSaveRequest request) {
		// 월 행을 잠근 뒤 최신 상태에서 선택지를 다시 계산한다. 실패하면 버전 증가도 함께 롤백된다.
		MonthSnapshot snapshot = adjustments.loadForAdjustment(month, expectedVersion);
		var simulation = simulator.evaluate(snapshot, request.toPreview(eventId));
		var selected = selectOption(simulation, request.optionCode());

		// LOWER_EXPECTED도 원래 입력한 금액에 서버의 조정값을 한 번만 적용한다.
		long expected = Math.addExact(request.expectedAmount(), selected.map(Option::expectedDelta).orElse(0L));
		long savedId;
		if (eventId == null) {
			savedId = events.insert(month, request.title(), request.date(), expected);
		} else {
			events.update(month, eventId, request.title(), request.date(), expected, simulation.settled());
			savedId = eventId;
		}
		selected.ifPresent(option -> applyOption(month, savedId, snapshot.plan(), option));
		return new EventResponse(snapshot.version(), savedId);
	}

	private static Optional<Option> selectOption(EventSimulator.Simulation simulation, String code) {
		var preview = simulation.preview();
		if (simulation.settled() || preview.shortfall() == 0) {
			if ("NONE".equals(code)) {
				return Optional.empty();
			}
		} else {
			var selected = preview.options().stream()
					.filter(option -> option.code().equals(code) && option.availableAfter() >= 0)
					.findFirst();
			if (selected.isPresent()) {
				return selected;
			}
		}
		throw new AdjustmentException(INVALID_OPTION, "현재 예산에서 적용할 수 없는 선택지입니다. 다시 미리보기해 주세요.", "optionCode");
	}

	private void applyOption(String month, long eventId, Plan plan, Option option) {
		option.budgetDelta().forEach((category, delta) -> {
			long amount = Math.addExact(plan.budget().get(category), delta);
			adjustments.updateBudget(month, category, amount);
			events.accumulateCut(month, eventId, category, Math.negateExact(delta));
		});
		if (option.savingDelta() != 0) {
			long saving = Math.addExact(plan.goal().monthlySaving(), option.savingDelta());
			adjustments.updateMonthlySaving(month, saving);
		}
	}
}
