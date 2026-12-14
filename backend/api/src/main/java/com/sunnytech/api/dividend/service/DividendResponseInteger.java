package com.sunnytech.api.dividend.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;

/** Protects integer fields exposed as JSON numbers to JavaScript clients. */
final class DividendResponseInteger {
  static final long MAX = 9_007_199_254_740_991L;

  private DividendResponseInteger() {}

  static long id(long value) {
    if (value <= 0) throw invalid();
    return value(value);
  }

  static long value(long value) {
    if (value < -MAX || value > MAX) throw invalid();
    return value;
  }

  static Long optional(Long value) {
    return value == null ? null : value(value.longValue());
  }

  private static BusinessException invalid() {
    return new BusinessException(ErrorCode.DIVIDEND_DATA_INTEGRITY_ERROR);
  }
}
