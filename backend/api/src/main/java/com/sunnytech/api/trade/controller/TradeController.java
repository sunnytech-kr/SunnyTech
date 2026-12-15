package com.sunnytech.api.trade.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.trade.dto.TradeRequest;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import com.sunnytech.api.trade.dto.TradeResponse;
import com.sunnytech.api.trade.service.TradeService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TradeController {
  private final TradeService trades;

  TradeController(TradeService trades) {
    this.trades = trades;
  }

  @PostMapping("/api/v1/trades")
  ResponseEntity<TradeResponse> execute(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestHeader(name = "Idempotency-Key", required = false) String key,
      @RequestBody JsonNode body) {
    if (key == null || key.isBlank()) {
      throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
    }
    if (key.codePointCount(0, key.length()) > 128
        || !key.equals(key.strip())
        || key.codePoints().anyMatch(Character::isISOControl)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    JsonNode quantity = body.path("quantity");
    if (!positiveInteger(quantity)) {
      throw new BusinessException(ErrorCode.INVALID_QUANTITY);
    }
    Side side =
        switch (body.path("side").asText()) {
          case "BUY" -> Side.BUY;
          case "REDEEM" -> Side.REDEEM;
          default -> throw new BusinessException(ErrorCode.INVALID_TRADE_SIDE);
        };
    JsonNode plantId = body.path("plantId");
    JsonNode priceVersion = body.path("priceVersion");
    if (!positiveInteger(plantId)
        || !priceVersion.isTextual()
        || priceVersion.textValue().isBlank()
        || priceVersion.textValue().length() > 64) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    var request =
        new TradeRequest(plantId.longValue(), side, quantity.longValue(), priceVersion.textValue());
    var result = trades.execute(member.memberId(), key, request);
    return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
        .body(result.trade());
  }

  private static boolean positiveInteger(JsonNode value) {
    return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() > 0;
  }
}
