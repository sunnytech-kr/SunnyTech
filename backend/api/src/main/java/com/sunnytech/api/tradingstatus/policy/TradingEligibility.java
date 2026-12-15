package com.sunnytech.api.tradingstatus.policy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;

/** Shared policy for status responses and future trade/price-refresh callers. */
public final class TradingEligibility {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private static final Set<String> TRADING_STATES = Set.of("ACTIVE", "SUSPENDED");

  private TradingEligibility() {}

  // Future price updaters retain this intent, never replace it with a new price's status.
  public static String adminStatus(String storedStatus, String legacyPriceStatus) {
    return storedStatus != null ? storedStatus : legacyPriceStatus;
  }

  public static boolean supportsTrading(String status) {
    return status != null && TRADING_STATES.contains(status);
  }

  public record Permission(boolean buyable, boolean redeemable) {}

  public static Permission evaluate(
      String adminStatus,
      String priceStatus,
      long unitPriceKrw,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      LocalDateTime nowUtc) {
    LocalDate today = nowUtc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST).toLocalDate();
    boolean permitted =
        supportsTrading(adminStatus)
            && supportsTrading(priceStatus)
            && unitPriceKrw > 0
            && effectiveAt != null
            && !nowUtc.isBefore(effectiveAt)
            && (validUntilAt == null || nowUtc.isBefore(validUntilAt))
            && operationStartDate != null
            && !today.isBefore(operationStartDate);
    // The entire final Korean calendar day is included; redemption can continue afterwards.
    return new Permission(
        permitted
            && "ACTIVE".equals(adminStatus)
            && operationEndDate != null
            && !today.isAfter(operationEndDate),
        permitted);
  }
}
