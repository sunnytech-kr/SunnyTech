package com.sunnytech.api.price.controller;

import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.price.dto.PriceHistory;
import com.sunnytech.api.price.service.PriceHistoryService;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
class PriceHistoryController {
  private final PriceHistoryService service;

  PriceHistoryController(PriceHistoryService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants/{plantId}/prices")
  PriceHistory read(
      @PathVariable long plantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
    return service.read(plantId, from, to);
  }

  @ExceptionHandler({
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorResponse> invalid() {
    var code = ErrorCode.INVALID_PERIOD;
    return ResponseEntity.status(code.status()).body(new ErrorResponse(code.name(), null));
  }
}
