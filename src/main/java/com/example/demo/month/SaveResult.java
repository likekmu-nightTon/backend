package com.example.demo.month;

/**
 * saveMonth의 결과.
 * version: 저장 후 새 버전 (응답의 "version").
 * targetId: 변경된 지출, 일정, 수입, 고정비 또는 목표 ID. 월 계획만 저장했으면 null.
 */
public record SaveResult(long version, Long targetId) {}
