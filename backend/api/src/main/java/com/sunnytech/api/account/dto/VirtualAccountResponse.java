package com.sunnytech.api.account.dto;

public record VirtualAccountResponse(
    long accountId, long initialCashKrw, long availableCashKrw, String currency) {}
