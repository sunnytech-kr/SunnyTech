package com.sunnytech.batch;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "koen.import.enabled", havingValue = "true")
class KoenImportRunner implements ApplicationRunner {
  private final Environment config;
  private final KoenGenerationWriter writer;

  KoenImportRunner(Environment config, KoenGenerationWriter writer) {
    this.config = config;
    this.writer = writer;
  }

  @Override
  public void run(ApplicationArguments args) throws Exception {
    LocalDate date = LocalDate.parse(config.getRequiredProperty("koen.date"));
    if (!date.isBefore(LocalDate.now(ZoneId.of("Asia/Seoul"))))
      throw new IllegalArgumentException("종료된 한국시간 날짜를 지정하세요.");
    String plant = config.getRequiredProperty("koen.plant-code");
    String unit = config.getRequiredProperty("koen.unit-code");
    long id = config.getRequiredProperty("koen.plant-id", Long.class);
    BigDecimal factor =
        switch (config.getRequiredProperty("koen.source-unit")) {
          case "kWh" -> BigDecimal.ONE;
          case "MWh" -> BigDecimal.valueOf(1000);
          default -> throw new IllegalArgumentException("원천 단위는 kWh 또는 MWh입니다.");
        };
    var values =
        new KoenSolarClient()
            .read(config.getRequiredProperty("KOEN_SERVICE_KEY"), date, plant, unit, factor);
    writer.save(id, plant, unit, date, values);
  }
}
