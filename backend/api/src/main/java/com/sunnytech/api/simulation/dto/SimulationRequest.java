package com.sunnytech.api.simulation.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.util.Set;

public record SimulationRequest(
    Long investmentAmountKrw, Long quantity, int holdingMonths, long assumedSellPriceKrw) {
  public static SimulationRequest parse(JsonNode body) {
    if (body.has("investmentAmountKrw") == body.has("quantity"))
      throw new BusinessException(ErrorCode.INVALID_INVESTMENT_INPUT);
    boolean amount = body.has("investmentAmountKrw");
    long input =
        integer(
            body.path(amount ? "investmentAmountKrw" : "quantity"),
            1,
            ErrorCode.INVALID_INVESTMENT_INPUT);
    long months = integer(body.path("holdingMonths"), 1, ErrorCode.INVALID_HORIZON);
    if (!Set.of(1L, 3L, 6L, 12L).contains(months))
      throw new BusinessException(ErrorCode.INVALID_HORIZON);
    long sell = integer(body.path("assumedSellPriceKrw"), 0, ErrorCode.INVALID_SELL_PRICE);
    return new SimulationRequest(amount ? input : null, amount ? null : input, (int) months, sell);
  }

  private static long integer(JsonNode value, int min, ErrorCode error) {
    if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < min)
      throw new BusinessException(error);
    return value.longValue();
  }
}
