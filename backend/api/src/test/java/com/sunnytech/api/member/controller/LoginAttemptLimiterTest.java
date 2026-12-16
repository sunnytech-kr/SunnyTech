package com.sunnytech.api.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LoginAttemptLimiterTest {
  @Test
  void admitsNewKeyWhenFullAndPreservesLimitForTrackedKeys() {
    var limiter = new LoginAttemptLimiter();
    var oldest = new LoginAttemptLimiter.Key("127.0.0.1", "oldest@example.com");
    var retained = new LoginAttemptLimiter.Key("127.0.0.1", "retained@example.com");
    for (int index = 0; index < 5; index++) {
      assertThat(limiter.reserve(oldest)).isZero();
    }
    for (int index = 0; index < 4094; index++) {
      var key = new LoginAttemptLimiter.Key("127.0.0.1", "account-" + index + "@example.com");
      assertThat(limiter.reserve(key)).isZero();
    }
    for (int index = 0; index < 5; index++) {
      assertThat(limiter.reserve(retained)).isZero();
    }

    assertThat(limiter.reserve(oldest)).isPositive();
    var newcomer = new LoginAttemptLimiter.Key("127.0.0.1", "new@example.com");
    assertThat(limiter.reserve(newcomer)).isZero();
    assertThat(limiter.reserve(retained)).isPositive();
    assertThat(limiter.reserve(oldest)).isZero();
  }
}
