package com.sunnytech.api.reconciliation.dto;

import java.time.OffsetDateTime;

public record ReconciliationResponse(String status, OffsetDateTime checkedAt, Checks checks) {
  public record Checks(
      long negativeAccountCount,
      long accountLedgerMismatchCount,
      long unitLedgerMismatchCount,
      long eventMismatchCount,
      long cashConservationMismatchCount,
      long unitSecondsMismatchCount,
      long allocatedPnlMismatchCount,
      long shareSupplyMismatchCount,
      long duplicateTradeCount,
      long duplicateDividendCount,
      long dividendAmountMismatchCount,
      long completedSettlementUnpaidCount) {
    public boolean passed() {
      return negativeAccountCount == 0
          && accountLedgerMismatchCount == 0
          && unitLedgerMismatchCount == 0
          && eventMismatchCount == 0
          && cashConservationMismatchCount == 0
          && unitSecondsMismatchCount == 0
          && allocatedPnlMismatchCount == 0
          && shareSupplyMismatchCount == 0
          && duplicateTradeCount == 0
          && duplicateDividendCount == 0
          && dividendAmountMismatchCount == 0
          && completedSettlementUnpaidCount == 0;
    }
  }
}
