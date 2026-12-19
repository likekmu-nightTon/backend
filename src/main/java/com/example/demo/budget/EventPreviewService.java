package com.example.demo.budget;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.example.demo.budget.AdjustmentException.Code.*;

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
		if (snapshot.plan() == null) {
			throw new AdjustmentException(PLAN_REQUIRED, "먼저 월 계획을 저장해 주세요.", null);
		}
		if (snapshot.version() != expectedVersion) {
			throw new AdjustmentException(STALE_VERSION, "월 계획이 변경됐습니다. 다시 조회해 주세요.", "X-Plan-Version");
		}
		return simulator.simulate(snapshot, request);
	}
}
