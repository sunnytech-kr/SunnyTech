package com.sunnytech.api.market.controller;

import com.sunnytech.api.generation.GenerationGranularity;
import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.market.dto.SmpTrend;
import com.sunnytech.api.market.service.SmpService;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
class SmpController {
  private final SmpService service;

  SmpController(SmpService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/market/smp")
  SmpTrend trend(
      @RequestParam LocalDate from,
      @RequestParam LocalDate to,
      @RequestParam(defaultValue = "MAINLAND") String region,
      @RequestParam(defaultValue = "MONTHLY") GenerationGranularity granularity) {
    return service.read(from, to, region, granularity);
  }

  @ExceptionHandler({
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorResponse> invalid() {
    return ResponseEntity.badRequest()
        .body(new ErrorResponse(ErrorCode.INVALID_PERIOD.name(), null));
  }
}
