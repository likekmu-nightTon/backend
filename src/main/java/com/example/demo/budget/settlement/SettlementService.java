package com.example.demo.budget.settlement;

import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.budget.web.MonthRequest;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthChange.*;
import com.example.demo.month.MonthStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

@Service
public class SettlementService {

	private final MonthStore store;
	private final SettlementSimulator simulator;

	public SettlementService(MonthStore store, SettlementSimulator simulator) {
		this.store = store;
		this.simulator = simulator;
	}

	public SettlementResponse settle(String month, long expectedVersion, long eventId, SettlementRequest request) {
		var snapshot = store.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		var preview = simulator.simulate(snapshot, eventId, request.actualAmount());
		var selected = preview.options().stream()
				.filter(option -> option.code().equals(request.optionCode()))
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(INVALID_OPTION,
						"현재 정산에 적용할 수 없는 선택지입니다. 다시 미리보기해 주세요.", "optionCode"));

		var changes = new ArrayList<MonthChange>();
		changes.add(new SettleEvent(eventId, request.actualAmount()));
		if (selected.savingDelta() != 0) {
			changes.add(new ChangeMonthlySaving(selected.savingDelta()));
		}
		selected.budgetDelta().forEach((category, delta) -> {
			changes.add(new ChangeBudget(category, delta));
			if (delta > 0 && selected.code().startsWith("RESTORE_")) {
				changes.add(new RestoreEventCut(eventId, category, delta));
			}
		});
		var saved = store.saveMonth(month, expectedVersion, changes);
		return new SettlementResponse(saved.version(), saved.targetId(), "SETTLED", request.actualAmount());
	}
}
