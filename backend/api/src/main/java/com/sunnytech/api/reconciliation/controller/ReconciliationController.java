package com.sunnytech.api.reconciliation.controller;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.reconciliation.dto.ReconciliationResponse;
import com.sunnytech.api.reconciliation.service.ReconciliationService;
import java.time.DateTimeException;
import java.time.YearMonth;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReconciliationController {
  private final ReconciliationService service;

  public ReconciliationController(ReconciliationService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/admin/reconciliation")
  public ResponseEntity<ReconciliationResponse> read(
      @RequestParam(required = false) String plantId,
      @RequestParam(required = false) String settlementMonth) {
    try {
      Long plant = plantId == null ? null : Long.valueOf(plantId);
      if (plant != null && (plant <= 0 || plant > 9_007_199_254_740_991L)
          || settlementMonth != null && !settlementMonth.matches("[0-9]{4}-[0-9]{2}"))
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      YearMonth month = settlementMonth == null ? null : YearMonth.parse(settlementMonth);
      return ResponseEntity.ok()
          .cacheControl(CacheControl.noStore())
          .body(service.read(plant, month));
    } catch (NumberFormatException | DateTimeException badFilter) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }
}
