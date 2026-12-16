package com.sunnytech.api.member.dto;

public record MemberSignupResult(
    long memberId, long accountId, long initialCashKrw, long availableCashKrw) {}
