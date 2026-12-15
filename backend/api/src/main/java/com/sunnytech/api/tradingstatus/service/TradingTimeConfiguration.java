package com.sunnytech.api.tradingstatus.service;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class TradingTimeConfiguration {
  @Bean
  Clock tradingClock() {
    return Clock.systemUTC();
  }
}
