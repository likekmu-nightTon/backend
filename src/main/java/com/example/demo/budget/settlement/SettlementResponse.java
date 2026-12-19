package com.example.demo.budget.settlement;

public record SettlementResponse(long version, long eventId, String status, long actualAmount) {}
