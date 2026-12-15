package com.sunnytech.api.trade.controller;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.history.HistoryQuery;
import com.sunnytech.api.global.history.PageResponse;
import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.trade.dto.TradeHistoryItem;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import com.sunnytech.api.trade.service.TradeHistoryService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TradeHistoryController {
  private static final long MAX_API_ID = 9_007_199_254_740_991L;
  private final TradeHistoryService history;

  TradeHistoryController(TradeHistoryService history) {
    this.history = history;
  }

  @GetMapping("/api/v1/trades")
  ResponseEntity<PageResponse<TradeHistoryItem>> findTrades(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestParam(required = false) String plantId,
      @RequestParam(required = false) String side,
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    var query = HistoryQuery.parse(from, to, page, size);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            history.findForMember(
                member.memberId(), parsePlantId(plantId), parseSide(side), query));
  }

  private static Long parsePlantId(String value) {
    if (value == null) {
      return null;
    }
    if (!value.matches("0*[1-9][0-9]{0,15}")) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    long id = Long.parseLong(value);
    if (id > MAX_API_ID) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return id;
  }

  private static Side parseSide(String value) {
    try {
      return value == null ? null : Side.valueOf(value);
    } catch (IllegalArgumentException e) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }
}
