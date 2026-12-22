package com.sunnytech.api.global.exception;

public class BusinessException extends RuntimeException {
  private final ErrorCode errorCode;

  public BusinessException(ErrorCode errorCode) {
    super(errorCode.name());
    this.errorCode = errorCode;
  }

  public boolean isClientError() {
    return errorCode.status().is4xxClientError();
  }

  public ErrorCode errorCode() {
    return errorCode;
  }
}
