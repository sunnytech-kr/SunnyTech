package com.sunnytech.api.member.controller;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class LoginAttemptLimiter {
  private static final int MAX_KEYS = 4096;
  private final int maxAttempts;

  public LoginAttemptLimiter() {
    this(5);
  }

  public LoginAttemptLimiter(int maxAttempts) {
    this.maxAttempts = maxAttempts;
  }

  private static final long WINDOW_SECONDS = 300;

  private final Clock clock = Clock.systemUTC();
  private final Map<Key, Window> attempts = new LinkedHashMap<>();

  public synchronized long reserve(Key key) {
    long now = clock.instant().getEpochSecond();
    Window window = attempts.get(key);
    if (window != null && window.expiresAt > now) {
      if (window.attempts >= maxAttempts) {
        return window.expiresAt - now;
      }
      window.attempts++;
      return 0;
    }
    if (window != null) {
      // A renewed window belongs at the end of the insertion order.
      attempts.remove(key);
    }
    if (attempts.size() >= MAX_KEYS) {
      attempts.values().removeIf(value -> value.expiresAt <= now);
      if (attempts.size() >= MAX_KEYS) {
        // Keep capacity bounded without blocking new keys. The oldest still-live
        // window loses its count and starts fresh if that key returns.
        var keys = attempts.keySet().iterator();
        keys.next();
        keys.remove();
      }
    }
    // Reserve before BCrypt so simultaneous requests cannot exceed the limit.
    attempts.put(key, new Window(now + WINDOW_SECONDS));
    return 0;
  }

  public synchronized void clear(Key key) {
    attempts.remove(key);
  }

  public record Key(String address, String email) {}

  private static final class Window {
    private final long expiresAt;
    private int attempts = 1;

    Window(long expiresAt) {
      this.expiresAt = expiresAt;
    }
  }
}
