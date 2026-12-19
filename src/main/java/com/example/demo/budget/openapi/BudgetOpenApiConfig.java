package com.example.demo.budget.openapi;

import com.example.demo.budget.adjustment.AdjustmentController;
import com.example.demo.budget.event.EventController;
import com.example.demo.budget.event.EventPreviewController;
import com.example.demo.budget.plan.PlanPreviewController;
import com.example.demo.budget.settlement.SettlementController;
import com.example.demo.budget.settlement.SettlementPreviewController;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static com.example.demo.budget.web.MonthRequest.VERSION_HEADER;

@Configuration(proxyBeanMethods = false)
class BudgetOpenApiConfig {

	private static final Set<Class<?>> CONTROLLERS = Set.of(PlanPreviewController.class, AdjustmentController.class,
			EventPreviewController.class, EventController.class, SettlementPreviewController.class, SettlementController.class);

	@Bean
	OpenAPI moneyPlanApi() {
		var components = new Components();
		BudgetRequestSchemas.register(components);
		var error = new ObjectSchema();
		error.setRequired(List.of("code", "message", "field"));
		components.addSchemas("BudgetError", error
				.addProperty("code", new StringSchema().description("오류 코드"))
				.addProperty("message", new StringSchema().description("오류 안내"))
				.addProperty("field", new StringSchema().types(Set.of("string", "null")).description("관련 필드 또는 null")));
		return new OpenAPI().components(components)
				.info(new Info().title("머니플랜 API").version("v1").description("""
						금액은 원 단위 정수입니다. B01은 저장된 데이터 없이 실행할 수 있습니다.

						GET과 B01에는 버전 헤더가 필요 없습니다. A03 최초 저장은 X-Plan-Version: 0을 사용합니다.
						이후 저장 및 B03·B07 미리보기에는 최신 X-Plan-Version을 보냅니다.
						미리보기는 버전을 유지하고 저장에 성공하면 버전이 1 증가합니다.
						목표 없는 정산 예시는 A03(목표 없음) → A05 → A06 → B04 → B07 순서로 실행하세요.
						A06에는 A05의 expenseId를, B07에는 B04의 eventId를 입력합니다.
						일정 등록 후 응답의 `eventId`와 `version`으로 B07을 호출한 다음, 선택한 코드로 B08을 실행하세요.
						예시의 월, 일정 ID, 버전은 테스트 데이터에 맞게 변경하세요. 저장과 삭제는 실제 데이터에 반영됩니다.
						"""))
				.tags(List.of(new Tag().name("월 예산"), new Tag().name("일정"), new Tag().name("일정 정산")));
	}

	@Bean
	OperationCustomizer budgetOperations() {
		return (operation, handler) -> {
			var controller = handler.getBeanType();
			if (!CONTROLLERS.contains(controller)) {
				return operation;
			}
			var parameters = operation.getParameters();
			parameters.forEach(parameter -> describe(parameter, operation.getOperationId()));

			var responses = operation.getResponses();
			boolean plan = controller == PlanPreviewController.class;
			responses.addApiResponse("400", error(plan ? "JSON 형식 오류" : "JSON 형식 또는 버전 헤더 오류",
					"INVALID_REQUEST", plan ? "JSON 요청 본문을 확인해 주세요." : "월 계획 버전을 확인해 주세요.",
					plan ? null : VERSION_HEADER));
			responses.addApiResponse("422", error("날짜(INVALID_DATE), 필수 필드(INVALID_FIELD) 또는 금액(INVALID_AMOUNT) 오류",
					"INVALID_DATE", "월은 YYYY-MM 형식으로 입력해 주세요.", "month"));
			if (plan) {
				return operation;
			}
			if (controller == EventPreviewController.class || parameters.stream().anyMatch(p -> p.getName().equals("eventId"))) {
				responses.addApiResponse("404", error("해당 월에 없는 일정", "NOT_FOUND", "해당 월에 일정이 없습니다.", "eventId"));
			}
			responses.addApiResponse("409", error(conflicts(operation.getOperationId()),
					"STALE_VERSION", "월 계획이 변경됐습니다. 다시 조회해 주세요.", VERSION_HEADER));
			responses.addApiResponse("500", error("데이터 처리 실패", "SAVE_FAILED", "예산 조정에 실패했습니다. 다시 시도해 주세요.", null));
			return operation;
		};
	}

	private static String conflicts(String operationId) {
		String common = "월 계획 미저장(PLAN_REQUIRED) 또는 버전 충돌(STALE_VERSION)";
		String option = ", 적용할 수 없는 선택지(INVALID_OPTION)";
		String settled = ", 정산된 일정의 예상액 변경(SETTLED_EVENT)";
		return switch (operationId) {
			case "updateEvent" -> common + option + settled;
			case "previewEvent" -> common + settled;
			case "applyAdjustment", "createEvent", "settleEvent" -> common + option;
			default -> common;
		};
	}

	private static void describe(Parameter parameter, String operationId) {
		switch (parameter.getName()) {
			case "month" -> parameter.description("대상 월(YYYY-MM)").example("2026-12")
					.schema(new StringSchema().pattern("^[1-9][0-9]{3}-(0[1-9]|1[0-2])$"));
			case "eventId" -> parameter.description("해당 월에 등록한 일정 ID").example(41)
					.schema(new IntegerSchema().format("int64").minimum(BigDecimal.ONE));
			case VERSION_HEADER -> {
				// 컨트롤러는 누락 시 공통 오류를 반환하려고 required=false로 받은 뒤 직접 검증한다.
				int version = switch (operationId) {
					case "previewEvent", "createEvent" -> 1;
					case "applyAdjustment", "deleteEvent" -> 3;
					default -> 2;
				};
				parameter.required(true).description("저장된 월 계획의 최신 버전").example(version)
						.schema(new IntegerSchema().format("int64").minimum(BigDecimal.ZERO));
			}
		}
	}

	private static ApiResponse error(String description, String code, String message, String field) {
		// springdoc은 객체의 null 필드를 생략하므로 오류 응답 예시에는 명시적인 JSON null을 넣는다.
		var example = JsonNodeFactory.instance.objectNode().put("code", code).put("message", message).put("field", field);
		var media = new MediaType().schema(new Schema<>().$ref("#/components/schemas/BudgetError")).example(example);
		return new ApiResponse().description(description).content(new Content().addMediaType("application/json", media));
	}
}
