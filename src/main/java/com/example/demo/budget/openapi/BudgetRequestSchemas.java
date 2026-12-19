package com.example.demo.budget.openapi;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.event.EventPreviewRequest;
import com.example.demo.common.money.MoneyLimits;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;

import java.math.BigDecimal;
import java.util.List;

import static com.example.demo.budget.event.EventPreviewRequest.Action.*;

/** JsonNode에서 직접 검증하는 필드와 작업별 필수 항목을 OpenAPI에 노출한다. */
final class BudgetRequestSchemas {

	private BudgetRequestSchemas() {}

	static void register(Components components) {
		var last = new ObjectSchema();
		var priority = new ObjectSchema();
		for (Category category : Category.values()) {
			required(last, category.name(), amount("지난달 지출액(원)"));
			required(priority, category.name(), choices(MonthSnapshot.Priority.values()));
		}
		var plan = new ObjectSchema();
		plan.addProperty("last", last);
		plan.addProperty("priority", priority);
		plan.setRequired(List.of("last", "priority"));
		components.addSchemas("PlanPreviewRequest", plan);

		var adjustment = new ObjectSchema();
		required(adjustment, "category", choices(Category.values()).description("예산을 초과한 항목"));
		required(adjustment, "optionCode", option("해당 항목의 경고에서 선택한 코드"));
		components.addSchemas("AdjustmentRequest", adjustment);

		var preview = new ComposedSchema();
		preview.addOneOfItem(event(CREATE));
		preview.addOneOfItem(event(UPDATE));
		preview.addOneOfItem(event(DELETE));
		components.addSchemas("EventPreviewRequest", preview);

		var save = new ObjectSchema();
		eventDetails(save);
		required(save, "optionCode", option("일정 미리보기에서 선택한 코드 또는 NONE"));
		components.addSchemas("EventSaveRequest", save);

		var actual = amount("실제 지출액(원). 0원도 정산할 수 있습니다.");
		var settlementPreview = new ObjectSchema();
		required(settlementPreview, "actualAmount", actual);
		components.addSchemas("SettlementPreviewRequest", settlementPreview);

		var settlement = new ObjectSchema();
		required(settlement, "actualAmount", actual);
		required(settlement, "optionCode", option("정산 미리보기의 options[].code 중 하나"));
		components.addSchemas("SettlementRequest", settlement);
	}

	private static ObjectSchema event(EventPreviewRequest.Action action) {
		var schema = new ObjectSchema();
		schema.setTitle(action.name());
		required(schema, "action", choices(action));
		if (action != CREATE) {
			required(schema, "eventId", new IntegerSchema().format("int64").minimum(BigDecimal.ONE));
		}
		if (action != DELETE) {
			eventDetails(schema);
		}
		return schema;
	}

	private static void eventDetails(ObjectSchema schema) {
		required(schema, "title", new StringSchema().minLength(1).maxLength(100).description("일정명"));
		required(schema, "date", new StringSchema().format("date").description("요청한 월의 날짜(YYYY-MM-DD)"));
		required(schema, "expectedAmount", amount("예상 지출액(원)"));
	}

	private static Schema<?> amount(String description) {
		return new IntegerSchema().format("int64").minimum(BigDecimal.ZERO)
				.maximum(BigDecimal.valueOf(MoneyLimits.MAX_WON)).description(description);
	}

	private static StringSchema choices(Enum<?>... values) {
		var schema = new StringSchema();
		for (var value : values) {
			schema.addEnumItem(value.name());
		}
		return schema;
	}

	private static Schema<?> option(String description) {
		return new StringSchema().minLength(1).description(description);
	}

	private static void required(ObjectSchema schema, String name, Schema<?> field) {
		schema.addProperty(name, field);
		schema.addRequiredItem(name);
		schema.setAdditionalProperties(false);
	}
}
