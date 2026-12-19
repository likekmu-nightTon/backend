package com.example.demo.month;

/**
 * saveMonth의 결과.
 * version: 저장 후 새 버전 (응답의 "version").
 * targetId: 이번 저장에서 대상이 된 지출 또는 일정 ID (응답의 "expenseId"/"eventId"). 계획만 저장했으면 null.
 */
public record SaveResult(long version, Long targetId) {}
