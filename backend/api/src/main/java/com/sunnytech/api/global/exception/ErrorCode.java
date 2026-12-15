package com.sunnytech.api.global.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
  DATA_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  IMPORT_NOT_FOUND(HttpStatus.NOT_FOUND),
  INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
  INVALID_PERIOD(HttpStatus.BAD_REQUEST),
  INVALID_PLANT_ID(HttpStatus.BAD_REQUEST),
  INVALID_SETTLEMENT_MONTH(HttpStatus.BAD_REQUEST),
  SETTLEMENT_MONTH_NOT_CLOSED(HttpStatus.CONFLICT),
  PLANT_NOT_ISSUED_FOR_PERIOD(HttpStatus.CONFLICT),
  SETTLEMENT_RECOVERY_REQUIRED(HttpStatus.CONFLICT),
  RECONCILIATION_FAILED(HttpStatus.CONFLICT),
  BATCH_START_FAILED(HttpStatus.SERVICE_UNAVAILABLE),
  PLANT_NOT_FOUND(HttpStatus.NOT_FOUND),
  DIVIDEND_NOT_FOUND(HttpStatus.NOT_FOUND),
  RUN_NOT_FOUND(HttpStatus.NOT_FOUND),
  TRADING_SUSPENDED(HttpStatus.CONFLICT),
  DUPLICATE_PLANT(HttpStatus.CONFLICT),
  PLANT_HAS_DEPENDENCIES(HttpStatus.CONFLICT),
  ALREADY_ISSUED(HttpStatus.CONFLICT),
  VALUATION_UNAVAILABLE(HttpStatus.CONFLICT),
  INVALID_PLANT_VALUE(HttpStatus.CONFLICT),
  ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
  INVALID_QUANTITY(HttpStatus.BAD_REQUEST),
  INVALID_TRADE_SIDE(HttpStatus.BAD_REQUEST),
  IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST),
  PRICE_VERSION_MISMATCH(HttpStatus.CONFLICT),
  PRICE_EXPIRED(HttpStatus.CONFLICT),
  IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT),
  INSUFFICIENT_BALANCE(HttpStatus.CONFLICT),
  INSUFFICIENT_INVENTORY(HttpStatus.CONFLICT),
  INSUFFICIENT_UNITS(HttpStatus.CONFLICT),
  INSUFFICIENT_REDEMPTION_FUNDS(HttpStatus.CONFLICT),
  TRADE_TEMPORARILY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  TRADE_PROCESSING_FAILED(HttpStatus.INTERNAL_SERVER_ERROR),
  DIVIDEND_DATA_INTEGRITY_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
  INVALID_EMAIL(HttpStatus.BAD_REQUEST, "유효한 이메일 주소를 입력해 주세요."),
  INVALID_PASSWORD(HttpStatus.BAD_REQUEST, "비밀번호는 영문, 숫자, 특수문자를 각각 하나 이상 포함한 8~20자여야 합니다."),
  INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 JSON 형식을 확인해 주세요."),
  EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 가입된 이메일입니다.");

  private final HttpStatus status;
  private final String message;

  ErrorCode(HttpStatus status) {
    this(status, null);
  }

  ErrorCode(HttpStatus status, String message) {
    this.status = status;
    this.message = message;
  }

  public HttpStatus status() {
    return status;
  }

  public String message() {
    return message;
  }
}
