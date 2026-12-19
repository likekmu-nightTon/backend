package com.example.demo.budget.adjustment;

import com.example.demo.budget.MonthlyCalculator;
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
		var selected = calculator.calculate(snapshot).warnings().stream()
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
}
