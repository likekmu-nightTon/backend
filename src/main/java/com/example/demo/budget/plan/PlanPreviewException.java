package com.example.demo.budget.plan;

final class PlanPreviewException extends RuntimeException {

	private final String code;
	private final String field;

	PlanPreviewException(String code, String message, String field) {
		super(message);
		this.code = code;
		this.field = field;
	}

	String code() {
		return code;
	}

	String field() {
		return field;
	}
}
