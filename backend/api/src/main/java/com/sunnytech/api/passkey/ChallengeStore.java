package com.sunnytech.api.passkey;

import java.util.Optional;

public interface ChallengeStore {
  void put(String sessionId, String purpose, String challenge, String optionsJson);

  /** Atomically consumes the options. An unavailable store must fail closed. */
  Optional<String> take(String sessionId, String purpose, String challenge);
}
