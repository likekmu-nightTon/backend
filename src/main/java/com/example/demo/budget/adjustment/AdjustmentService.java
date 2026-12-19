package com.example.demo.budget.adjustment;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.budget.persistence.AdjustmentRepository;
import com.example.demo.budget.web.AdjustmentException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_OPTION;

@Service
public class AdjustmentService {

	private final AdjustmentRepository repository;
	private final MonthlyCalculator calculator;

	public AdjustmentService(AdjustmentRepository repository, MonthlyCalculator calculator) {
		this.repository = repository;
		this.calculator = calculator;
	}

	@Transactional
	public AdjustmentResponse apply(String month, long expectedVersion, AdjustmentRequest request) {
		// 버전 검사로 월 행을 먼저 잠근다. 검증이나 저장 실패 시 버전 증가도 롤백한다.
		MonthSnapshot snapshot = repository.loadForAdjustment(month, expectedVersion);
		var selected = calculator.calculate(snapshot).warnings().stream()
				.filter(warning -> warning.category() == request.category())
				.flatMap(warning -> warning.options().stream())
				.filter(option -> option.code().equals(request.optionCode()))
				.findFirst()
				.orElseThrow(() -> new AdjustmentException(INVALID_OPTION,
						"현재 예산에서 적용할 수 없는 조정안입니다.", "optionCode"));

		selected.budgetDelta().forEach((category, delta) -> {
			long amount = Math.addExact(snapshot.plan().budget().get(category), delta);
			repository.updateBudget(month, category, amount);
		});
		return new AdjustmentResponse(snapshot.version());
	}
}
