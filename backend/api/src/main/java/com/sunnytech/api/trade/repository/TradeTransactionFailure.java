package com.sunnytech.api.trade.repository;

import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import org.springframework.transaction.TransactionSystemException;

public final class TradeTransactionFailure {
  private TradeTransactionFailure() {}

  public static boolean isRetryable(TransactionSystemException failure) {
    return failure.contains(SQLTransientException.class)
        || failure.contains(SQLRecoverableException.class);
  }
}
