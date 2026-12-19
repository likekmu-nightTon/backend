package com.example.demo.budget;

public record SettlementResponse(long version, long eventId, String status, long actualAmount) {}
