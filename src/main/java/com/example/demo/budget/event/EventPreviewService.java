package com.example.demo.budget.event;

import com.example.demo.budget.web.MonthRequest;
import com.example.demo.month.MonthStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventPreviewService {

	private final MonthStore store;
	private final EventSimulator simulator;

	public EventPreviewService(MonthStore store, EventSimulator simulator) {
		this.store = store;
		this.simulator = simulator;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public EventPreviewResponse preview(String month, long expectedVersion, EventPreviewRequest request) {
		var snapshot = store.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		return simulator.simulate(snapshot, request);
	}
}
