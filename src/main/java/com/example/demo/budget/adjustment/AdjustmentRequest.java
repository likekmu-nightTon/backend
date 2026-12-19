package com.example.demo.budget.adjustment;

import com.example.demo.budget.Category;
import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;
import com.example.demo.common.json.JsonFields;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record AdjustmentRequest(Category category, String optionCode, Map<String, Long> allocations,
		Leftover leftover) {
	public enum Destination { GOAL, CATEGORY, AVAILABLE }

	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	public record Leftover(Destination type, Long goalId, Category category) {
		static Leftover parse(JsonNode body) {
			if (!body.has("leftover")) return null;
			var node = JsonFields.object(body, "leftover", "leftover");
			var type = JsonFields.code(node, "type", "leftover.type", Destination.class);
			if (node.size() != (type == Destination.AVAILABLE ? 1 : 2)) {
				throw new AdjustmentException(INVALID_FIELD, "남은 금액의 사용처 하나를 지정해 주세요.", "leftover");
			}
			return switch (type) {
				case AVAILABLE -> new Leftover(type, null, null);
				case CATEGORY -> new Leftover(type, null, JsonFields.code(node, "category", "leftover.category", Category.class));
				case GOAL -> {
					var goal = node.path("goalId");
					if (!goal.isIntegralNumber() || !goal.canConvertToLong() || goal.longValue() <= 0) {
						throw new AdjustmentException(INVALID_FIELD, "목표 ID를 확인해 주세요.", "leftover.goalId");
					}
					yield new Leftover(type, goal.longValue(), null);
				}
			};
		}
	}

	public AdjustmentRequest(Category category, String optionCode) {
		this(category, optionCode, Map.of(), null);
	}

	static AdjustmentRequest from(JsonNode body) {
		Category category;
		try {
			category = Category.valueOf(body.path("category").asString(""));
		} catch (IllegalArgumentException e) {
			throw new AdjustmentException(INVALID_FIELD, "소비 항목을 확인해 주세요.", "category");
		}
		if (body.has("allocations")) {
			var items = body.path("allocations");
			var leftover = Leftover.parse(body);
			if (body.size() != (leftover == null ? 2 : 3) || !items.isArray() || items.isEmpty()) {
				throw new AdjustmentException(INVALID_FIELD, "단일 선택 또는 분할 배분 중 하나를 입력해 주세요.", "allocations");
			}
			var allocations = new LinkedHashMap<String, Long>();
			for (var item : items) {
				var key = JsonFields.text(item, "optionCode", "allocations.optionCode", 40, false);
				long amount = JsonFields.amount(item, "amount", "allocations.amount", 1);
				if (item.size() != 2 || allocations.putIfAbsent(key, amount) != null) {
					throw new AdjustmentException(INVALID_FIELD, "같은 항목을 중복 적용할 수 없습니다.", "allocations");
				}
			}
			return new AdjustmentRequest(category, null, Map.copyOf(allocations), leftover);
		}
		var code = body.path("optionCode");
		if (!code.isString() || code.asString().isBlank()) {
			throw new AdjustmentException(INVALID_FIELD, "조정안을 선택해 주세요.", "optionCode");
		}
		// 변경 금액은 저장 직전의 지출 누계로만 결정한다.
		if (body.size() != 2) {
			throw new AdjustmentException(INVALID_FIELD, "category와 optionCode만 보내 주세요.", null);
		}
		return new AdjustmentRequest(category, code.asString());
	}
}
