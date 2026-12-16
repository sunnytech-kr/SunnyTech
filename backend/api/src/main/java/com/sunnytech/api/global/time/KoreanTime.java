package com.sunnytech.api.global.time;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

public final class KoreanTime {
  public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

  private KoreanTime() {}

  /** Converts a UTC DATETIME value to Korean business time, preserving an absent value. */
  public static OffsetDateTime fromUtc(LocalDateTime utc) {
    return utc == null
        ? null
        : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(ZONE).toOffsetDateTime();
  }
}
