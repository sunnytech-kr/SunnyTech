package com.sunnytech.api.account.dto;

import java.time.OffsetDateTime;

public record AccountTransactionResponse(
    long transactionId,
    String type,
    String direction,
    long amountKrw,
    long balanceAfterKrw,
    long referenceId,
    OffsetDateTime createdAt) {}
