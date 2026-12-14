package com.sunnytech.batch.settlement;

final class SettlementReconciliationException extends RuntimeException {
  SettlementReconciliationException(String message) {
    super(message);
  }

  static boolean matches(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SettlementReconciliationException) {
        return true;
      }
    }
    return false;
  }
}
