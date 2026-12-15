package com.sunnytech.api.trade.dto;

public record TradeRequest(long plantId, Side side, long quantity, String priceVersion) {
  public enum Side {
    BUY,
    REDEEM
  }
}
