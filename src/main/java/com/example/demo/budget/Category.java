package com.example.demo.budget;

import java.util.EnumSet;

public enum Category {
	FOOD, TRANSIT, SUBSCRIPTION, SHOPPING, CAFE, DAILY, HOBBY, SOCIAL;

	/** 기존 7개, 앱의 7개 또는 카페와 약속을 모두 쓰는 8개 계획을 지원한다. */
	public static EnumSet<Category> planKeys(boolean cafe, boolean social) {
		var keys = EnumSet.allOf(Category.class);
		if (!social) keys.remove(SOCIAL);
		else if (!cafe) keys.remove(CAFE);
		return keys;
	}

	public static Category forEvent(String category) {
		if (category == null) return null;
		return switch (category) {
			case "SOCIAL" -> SOCIAL;
			case "FOOD" -> FOOD;
			case "SHOPPING" -> SHOPPING;
			case "HOBBY" -> HOBBY;
			default -> null;
		};
	}
}
