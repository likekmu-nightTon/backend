package com.example.demo.budget.openapi;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.event.EventMetadata;
import com.example.demo.budget.event.EventPreviewRequest;
import com.example.demo.common.money.MoneyLimits;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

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
		planKeys(last);
		planKeys(priority);
		var plan = new ObjectSchema();
		plan.addProperty("last", last);
		plan.addProperty("priority", priority);
		plan.setRequired(List.of("last", "priority"));
		components.addSchemas("PlanPreviewRequest", plan);
		components.addSchemas("PlanSaveRequest", planSave(last, priority));
		components.addSchemas("ExpenseSaveRequest", expenseSave());

		var adjustment = new ObjectSchema();
		required(adjustment, "category", choices(Category.values()).description("예산을 초과한 항목"));
		adjustment.addProperty("optionCode", option("단일 배분 시 경고에서 선택한 코드"));
		var part = new ObjectSchema();
		required(part, "optionCode", option("CUT_항목코드 또는 USE_AVAILABLE"));
		required(part, "amount", amount("배분액").minimum(BigDecimal.ONE));
		var single = new ObjectSchema();
		single.setRequired(List.of("optionCode"));
		adjustment.addProperty("allocations", new ArraySchema().items(part).minItems(1));
		var leftover = new ObjectSchema();
		required(leftover, "type", choices(com.example.demo.budget.adjustment.AdjustmentRequest.Destination.values()));
		leftover.addProperty("goalId", new IntegerSchema().format("int64").minimum(BigDecimal.ONE));
		leftover.addProperty("category", choices(Category.values()));
		leftover.setDescription("총 감액이 초과액보다 클 때 필수. GOAL은 goalId, CATEGORY는 category, AVAILABLE은 type만 입력합니다.");
		adjustment.addProperty("leftover", leftover);
		var split = new ObjectSchema();
		split.setRequired(List.of("allocations"));
		adjustment.addOneOfItem(single);
		adjustment.addOneOfItem(split);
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

	private static ObjectSchema planSave(ObjectSchema last, ObjectSchema priority) {
		var income = new ObjectSchema();
		income.addProperty("allowance", amount("용돈(원)"));
		income.addProperty("partTime", amount("아르바이트비(원)"));
		income.addProperty("other", amount("기타 수입(원)"));
		income.setRequired(List.of("allowance", "partTime", "other"));

		var budget = new ObjectSchema();
		for (Category category : Category.values()) {
			required(budget, category.name(), amount("이번 달 예산(원)"));
		}

		planKeys(budget);
		var goal = new ObjectSchema();
		goal.setTypes(Set.of("object", "null"));
		goal.setDescription("목표가 없으면 필드를 생략하지 말고 null을 보냅니다.");
		goal.addProperty("name", new StringSchema().minLength(1).maxLength(100).description("목표명. 공백만 입력할 수 없습니다."));
		goal.addProperty("targetDate", new StringSchema().types(Set.of("string", "null")).format("date")
				.description("목표일(YYYY-MM-DD). 기존 기한 없는 대표 목표를 유지할 때만 null"));
		goal.addProperty("targetAmount", amount("목표 금액(원)").minimum(BigDecimal.ONE));
		goal.addProperty("savedAmount", amount("이미 모은 금액(원)"));
		goal.addProperty("monthlySaving", amount("이번 달 저축 계획액(원)"));
		goal.setRequired(List.of("name", "targetDate", "targetAmount", "savedAmount", "monthlySaving"));

		var plan = new ObjectSchema();
		plan.addProperty("income", income);
		plan.addProperty("last", last);
		plan.addProperty("priority", priority);
		plan.addProperty("budget", budget);
		plan.addProperty("goal", goal);
		plan.setRequired(List.of("income", "last", "priority", "budget", "goal"));
		return plan;
	}

	private static ObjectSchema expenseSave() {
		var expense = new ObjectSchema();
		expense.addProperty("date", new StringSchema().format("date").description("요청한 월의 지출일(YYYY-MM-DD)"));
		expense.addProperty("category", choices(Category.values()).description("지출 항목"));
		expense.addProperty("amount", amount("지출 금액(원)").minimum(BigDecimal.ONE));
		expense.addProperty("memo", new StringSchema().types(Set.of("string", "null")).maxLength(500)
				.description("생략하거나 null을 보내면 빈 문자열로 저장합니다."));
		expense.setRequired(List.of("date", "category", "amount"));
		return expense;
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
		schema.addProperty("category", choices(EventMetadata.Kind.values()).description("일정 분류"));
		schema.addProperty("startTime", new StringSchema().types(Set.of("string", "null"))
				.pattern("^([01][0-9]|2[0-3]):[0-5][0-9]$").description("한국 시간 HH:mm. null은 종일 일정"));
		schema.addProperty("googleEventId", new StringSchema().maxLength(1024).description("가져온 Google 일정 식별자"));
		required(schema, "title", new StringSchema().minLength(1).maxLength(100).description("일정명"));
		required(schema, "date", new StringSchema().format("date").description("요청한 월의 날짜(YYYY-MM-DD)"));
		var estimate = amount("미입력은 null, 0원은 비용 없는 일정. 수정 시 생략하면 기존 값 유지");
		estimate.setTypes(Set.of("integer", "null"));
		schema.addProperty("expectedAmount", estimate);
	}

	private static void planKeys(ObjectSchema map) {
		map.setRequired(List.of("FOOD", "TRANSIT", "SUBSCRIPTION", "SHOPPING", "DAILY", "HOBBY"));
		map.setDescription("공통 6항목과 CAFE 또는 SOCIAL 중 하나 이상. last, priority, budget의 구성이 같아야 합니다.");
		for (var key : List.of("CAFE", "SOCIAL")) {
			var branch = new ObjectSchema();
			branch.setRequired(List.of(key));
			map.addAnyOfItem(branch);
		}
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
