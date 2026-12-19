package com.example.demo.budget.settlement;

import com.example.demo.budget.persistence.AdjustmentRepository;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

@Service
public class SettlementService {

	private final AdjustmentRepository adjustments;
	private final SettlementSimulator simulator;
	private final SettlementRepository settlements;

	public SettlementService(AdjustmentRepository adjustments, SettlementSimulator simulator,
			SettlementRepository settlements) {
		this.adjustments = adjustments;
		this.simulator = simulator;
		this.settlements = settlements;
	}

	@Transactional
	public SettlementResponse settle(String month, long expectedVersion, long eventId, SettlementRequest request) {
		// 월 행을 잠근 뒤 직전 정산액과 남은 복구 한도를 포함해 미리보기를 다시 계산한다.
		var snapshot = adjustments.loadForAdjustment(month, expectedVersion);
		var preview = simulator.simulate(snapshot, eventId, request.actualAmount());
		var selected = preview.options().stream()
				.filter(option -> option.code().equals(request.optionCode()))
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(INVALID_OPTION,
						"현재 정산에 적용할 수 없는 선택지입니다. 다시 미리보기해 주세요.", "optionCode"));

		settlements.updateActualAmount(month, eventId, request.actualAmount());
		var plan = snapshot.plan();
		if (selected.savingDelta() != 0) {
			long saving = Math.addExact(plan.goal().monthlySaving(), selected.savingDelta());
			adjustments.updateMonthlySaving(month, saving);
		}
		selected.budgetDelta().forEach((category, delta) -> {
			long budget = Math.addExact(plan.budget().get(category), delta);
			adjustments.updateBudget(month, category, budget);
			if (selected.code().startsWith("RESTORE_")) {
				settlements.restoreCut(month, eventId, category, delta);
			}
		});
		return new SettlementResponse(snapshot.version(), eventId, "SETTLED", request.actualAmount());
	}
}
