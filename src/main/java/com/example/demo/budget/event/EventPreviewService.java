package com.example.demo.budget.event;

import com.example.demo.budget.persistence.MonthSnapshotReader;
import com.example.demo.budget.web.MonthRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventPreviewService {

	private final MonthSnapshotReader reader;
	private final EventSimulator simulator;

	public EventPreviewService(MonthSnapshotReader reader, EventSimulator simulator) {
		this.reader = reader;
		this.simulator = simulator;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public EventPreviewResponse preview(String month, long expectedVersion, EventPreviewRequest request) {
		var snapshot = reader.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		return simulator.simulate(snapshot, request);
	}
}
