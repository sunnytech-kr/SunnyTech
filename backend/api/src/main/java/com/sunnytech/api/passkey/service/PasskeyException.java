package com.sunnytech.api.passkey.service;

public final class PasskeyException extends RuntimeException {
  public PasskeyException(String code) {
    super(code);
  }
}
