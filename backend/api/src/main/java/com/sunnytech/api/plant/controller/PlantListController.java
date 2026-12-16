package com.sunnytech.api.plant.controller;

import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plant.dto.PlantListResponse;
import com.sunnytech.api.plant.service.PlantListService;
import java.math.BigDecimal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
class PlantListController {
  private final PlantListService service;

  PlantListController(PlantListService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants")
  PlantListResponse list(
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) String region,
      @RequestParam(required = false) BigDecimal minDividendYieldPct,
      @RequestParam(required = false) String riskLevel,
      @RequestParam(defaultValue = "NAME") String sortBy,
      @RequestParam(defaultValue = "ASC") String sortDirection,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return service.list(
        keyword, region, minDividendYieldPct, riskLevel, sortBy, sortDirection, page, size);
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ResponseEntity<ErrorResponse> invalid() {
    return ResponseEntity.badRequest()
        .body(new ErrorResponse(ErrorCode.INVALID_REQUEST.name(), null));
  }
}
