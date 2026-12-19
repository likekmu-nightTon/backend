package com.example.demo.budget.event;

import com.example.demo.budget.MonthlyCalculation.Option;
import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.budget.web.MonthRequest;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

@Service
public class EventService {

	private final MonthStore store;
	private final EventSimulator simulator;

	public EventService(MonthStore store, EventSimulator simulator) {
		this.store = store;
		this.simulator = simulator;
	}

	public EventResponse create(String month, long expectedVersion, EventSaveRequest request) {
		return save(month, expectedVersion, null, request);
	}

	public EventResponse update(String month, long expectedVersion, long eventId, EventSaveRequest request) {
		return save(month, expectedVersion, eventId, request);
	}

	public EventResponse delete(String month, long expectedVersion, long eventId) {
		var saved = store.saveMonth(month, expectedVersion, List.of(new DeleteEvent(eventId)));
		return new EventResponse(saved.version(), saved.targetId());
	}

	private EventResponse save(String month, long expectedVersion, Long eventId, EventSaveRequest request) {
		var snapshot = store.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		var simulation = simulator.evaluate(snapshot, request.toPreview(eventId));
		var selected = selectOption(simulation, request.optionCode());

		// LOWER_EXPECTED도 원래 입력한 금액에 서버의 조정값을 한 번만 적용한다.
		Long expected = simulation.estimate() == null ? null : Math.addExact(simulation.estimate(), selected.map(Option::expectedDelta).orElse(0L));
		var changes = new ArrayList<MonthChange>();
		if (eventId == null) {
			changes.add(new AddEvent(request.title(), request.date(), expected));
		} else {
			changes.add(new UpdateEvent(eventId, request.title(), request.date(), expected));
		}
		if (request.metadata() != null && request.metadata().size() > 0) {
			changes.add(new SaveEventMetadata(eventId, request.metadata()));
		}
		selected.ifPresent(option -> addOptionChanges(changes, eventId, option));
		var saved = store.saveMonth(month, expectedVersion, changes);
		return new EventResponse(saved.version(), saved.targetId());
	}

	private static Optional<Option> selectOption(EventSimulator.Simulation simulation, String code) {
		var preview = simulation.preview();
		if (simulation.settled() || simulation.estimate() == null || preview.shortfall() == 0) {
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

	private static void addOptionChanges(List<MonthChange> changes, Long eventId, Option option) {
		option.budgetDelta().forEach((category, delta) -> {
			changes.add(new ChangeBudget(category, delta));
			// 새 일정은 앞선 AddEvent에서 발급한 ID를 MonthStore가 연결한다.
			if (delta < 0) changes.add(new AddEventCut(eventId, category, Math.negateExact(delta)));
		});
		if (option.savingDelta() != 0) {
			changes.add(new ChangeMonthlySaving(option.savingDelta()));
		}
	}
}
