package com.example.demo.budget.web;

import org.springframework.http.HttpStatus;

public final class AdjustmentException extends RuntimeException {

	public enum Code {
		INVALID_REQUEST(HttpStatus.BAD_REQUEST),
		NOT_FOUND(HttpStatus.NOT_FOUND),
		INVALID_AMOUNT(HttpStatus.UNPROCESSABLE_CONTENT),
		INVALID_DATE(HttpStatus.UNPROCESSABLE_CONTENT),
		INVALID_FIELD(HttpStatus.UNPROCESSABLE_CONTENT),
		PLAN_REQUIRED(HttpStatus.CONFLICT),
		STALE_VERSION(HttpStatus.CONFLICT),
		SETTLED_EVENT(HttpStatus.CONFLICT),
		INVALID_OPTION(HttpStatus.CONFLICT),
		SAVE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR);

		final HttpStatus status;

		Code(HttpStatus status) {
			this.status = status;
		}
	}

	private final Code code;
	final String field;

	public AdjustmentException(Code code, String message, String field) {
		super(message);
		this.code = code;
		this.field = field;
	}

	public Code code() {
		return code;
	}
}
