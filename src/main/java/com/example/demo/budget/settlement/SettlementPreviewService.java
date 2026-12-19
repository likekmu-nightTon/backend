package com.example.demo.budget.settlement;

import com.example.demo.budget.persistence.MonthSnapshotReader;
import com.example.demo.budget.web.MonthRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettlementPreviewService {

	private final MonthSnapshotReader reader;
	private final SettlementSimulator simulator;

	public SettlementPreviewService(MonthSnapshotReader reader, SettlementSimulator simulator) {
		this.reader = reader;
		this.simulator = simulator;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public SettlementPreviewResponse preview(String month, long expectedVersion, long eventId,
			SettlementPreviewRequest request) {
		var snapshot = reader.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		return simulator.simulate(snapshot, eventId, request.actualAmount());
	}
}
