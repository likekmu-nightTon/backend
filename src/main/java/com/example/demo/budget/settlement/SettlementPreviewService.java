package com.example.demo.budget.settlement;

import com.example.demo.budget.web.MonthRequest;
import com.example.demo.month.MonthStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettlementPreviewService {

	private final MonthStore store;
	private final SettlementSimulator simulator;

	public SettlementPreviewService(MonthStore store, SettlementSimulator simulator) {
		this.store = store;
		this.simulator = simulator;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public SettlementPreviewResponse preview(String month, long expectedVersion, long eventId,
			SettlementPreviewRequest request) {
		var snapshot = store.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		return simulator.simulate(snapshot, eventId, request.actualAmount());
	}
}
