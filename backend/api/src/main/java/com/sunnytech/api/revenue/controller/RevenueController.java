package com.sunnytech.api.revenue.controller;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.revenue.dto.RevenueResponse;
import com.sunnytech.api.revenue.service.RevenueService;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RevenueController {
  private final RevenueService service;

  RevenueController(RevenueService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants/{plantId}/revenue")
  RevenueResponse revenue(
      @PathVariable("plantId") long plantId,
      @RequestParam("fromMonth") String fromMonth,
      @RequestParam("toMonth") String toMonth) {
    return service.read(plantId, parseMonth(fromMonth), parseMonth(toMonth));
  }

  private YearMonth parseMonth(String value) {
    try {
      return YearMonth.parse(value);
    } catch (DateTimeParseException e) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
  }
}
