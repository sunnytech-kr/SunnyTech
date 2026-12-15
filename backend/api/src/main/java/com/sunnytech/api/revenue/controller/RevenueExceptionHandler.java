package com.sunnytech.api.revenue.controller;

import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = RevenueController.class)
class RevenueExceptionHandler {
  @ExceptionHandler({
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorResponse> handleBindingError() {
    var code = ErrorCode.INVALID_PERIOD;
    return ResponseEntity.status(code.status())
        .body(new ErrorResponse(code.name(), code.message()));
  }
}
