package com.example.demo.expense;

import java.util.List;

import com.example.demo.budget.MonthlyCalculation.Warning;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

@JsonPropertyOrder({"version", "expenseId", "warnings"})
public record ExpenseResponse(long version, long expenseId, List<Warning> warnings) {}
