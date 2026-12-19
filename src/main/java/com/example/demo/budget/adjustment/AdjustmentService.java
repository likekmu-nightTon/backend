package com.example.demo.budget.adjustment;

import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.MonthlyCalculation;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.AdjustmentOptionGenerator;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.budget.web.MonthRequest;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthChange.ChangeBudget;
import com.example.demo.month.MonthStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

@Service
public class AdjustmentService {

	private final MonthStore store;
	private final MonthlyCalculator calculator;

	public AdjustmentService(MonthStore store, MonthlyCalculator calculator) {
		this.store = store;
		this.calculator = calculator;
	}

	public AdjustmentResponse apply(String month, long expectedVersion, AdjustmentRequest request) {
		var snapshot = store.loadMonth(month);
		MonthRequest.checkVersion(snapshot, expectedVersion);
		var result = calculator.calculate(snapshot);
		if (!request.allocations().isEmpty()) {
			return split(month, snapshot, result, request);
		}
		var selected = result.warnings().stream()
				.filter(warning -> warning.category() == request.category())
				.flatMap(warning -> warning.options().stream())
				.filter(option -> option.code().equals(request.optionCode()))
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(INVALID_OPTION,
						"현재 예산에서 적용할 수 없는 조정안입니다.", "optionCode"));

		var changes = new ArrayList<MonthChange>();
		selected.budgetDelta().forEach((category, delta) -> changes.add(new ChangeBudget(category, delta)));
		var saved = store.saveMonth(month, expectedVersion, changes);
		return new AdjustmentResponse(saved.version());
	}
	private AdjustmentResponse split(String month, MonthSnapshot snapshot, MonthlyCalculation result, AdjustmentRequest request) {
		var warning = result.warnings().stream().filter(w -> w.category() == request.category())
				.findFirst().orElseThrow(AdjustmentService::invalidSplit);
		long total = 0;
		long cuts = 0;
		var changes = new ArrayList<MonthChange>();
		for (var entry : request.allocations().entrySet()) {
			long amount = entry.getValue();
			total = MoneyLimits.add(total, amount, "allocations.amount");
			if ("USE_AVAILABLE".equals(entry.getKey())) continue;
			var source = result.categories().stream()
					.filter(c -> ("CUT_" + c.category()).equals(entry.getKey()) && c.category() != request.category())
					.filter(c -> AdjustmentOptionGenerator.canCut(snapshot.plan(), c, amount))
					.findFirst().orElseThrow(AdjustmentService::invalidSplit);
			cuts += amount;
			changes.add(new ChangeBudget(source.category(), -amount));
		}
		// 초과 지출은 이미 여유 금액에서 빠졌으므로 실제 절감분만 복구한다.
		long surplus = total - warning.excess();
		var destination = request.leftover();
		if (surplus < 0 || (surplus > 0) != (destination != null)) throw invalidSplit();
		if (cuts < total && (surplus > 0 || warning.available() + cuts < 0)) throw invalidSplit();
		if (surplus > 0) {
			switch (destination.type()) {
				case GOAL -> changes.add(new MonthChange.DepositSurplus(destination.goalId(), surplus));
				case CATEGORY -> {
					var target = destination.category();
					if (!snapshot.plan().budget().containsKey(target) || request.allocations().containsKey("CUT_" + target)) {
						throw invalidSplit();
					}
					changes.add(new ChangeBudget(target, surplus));
				}
				case AVAILABLE -> { /* 감액한 잔액을 월 여유 금액으로 유지한다. */ }
			}
		}
		changes.add(new ChangeBudget(request.category(), AdjustmentOptionGenerator.targetIncrease(snapshot.plan(), warning.category(), warning.excess())));
		var saved = store.saveMonth(month, snapshot.version(), changes);
		return surplus == 0 ? new AdjustmentResponse(saved.version())
				: new AdjustmentResponse(saved.version(), warning.excess(), surplus, destination);
	}

	private static AdjustmentException invalidSplit() {
		return new AdjustmentException(INVALID_OPTION, "항목별 잔여 예산과 배분 합계를 확인해 주세요.", "allocations");
	}
}
