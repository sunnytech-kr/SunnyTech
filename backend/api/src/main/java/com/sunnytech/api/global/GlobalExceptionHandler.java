package com.sunnytech.api.global;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class GlobalExceptionHandler {
  @ExceptionHandler(BusinessException.class)
  ResponseEntity<ErrorResponse> handleBusinessException(BusinessException exception) {
    return response(exception.errorCode());
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ErrorResponse> handleUnreadableRequest() {
    return response(ErrorCode.INVALID_REQUEST);
  }

  @ExceptionHandler({
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorResponse> handleBindingError(Exception exception, HandlerMethod handler)
      throws Exception {
    // Only these read APIs define INVALID_PERIOD for request binding failures.
    return switch (handler.getBeanType().getPackageName()) {
      case "com.sunnytech.api.generation.controller", "com.sunnytech.api.revenue.controller" ->
          response(ErrorCode.INVALID_PERIOD);
      case "com.sunnytech.api.plant.controller" -> response(ErrorCode.INVALID_PLANT_ID);
      case "com.sunnytech.api.dataimport.controller",
              "com.sunnytech.api.plantadmin.controller",
              "com.sunnytech.api.tradingstatus.controller",
              "com.sunnytech.api.settlement.controller" ->
          response(ErrorCode.INVALID_REQUEST);
      default -> throw exception;
    };
  }

  private ResponseEntity<ErrorResponse> response(ErrorCode code) {
    return ResponseEntity.status(code.status())
        .body(new ErrorResponse(code.name(), code.message()));
  }
}
