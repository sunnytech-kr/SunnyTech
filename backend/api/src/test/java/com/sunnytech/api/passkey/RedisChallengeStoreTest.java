package com.sunnytech.api.passkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisConnectionException;
import redis.clients.jedis.params.SetParams;

class RedisChallengeStoreTest {
  @Test
  void keyIsOpaqueSessionBoundAndOptionsCannotBeOverwritten() {
    var redis = mock(JedisPooled.class);
    var store = new RedisChallengeStore(redis);
    var ttl = SetParams.setParams().nx().ex(120);
    when(redis.set(anyString(), eq("options"), eq(ttl))).thenReturn("OK", (String) null);
    store.put("session", "register:1", "challenge", "options");
    var key = ArgumentCaptor.forClass(String.class);
    verify(redis).set(key.capture(), eq("options"), eq(ttl));
    assertThat(key.getValue()).matches("sunnytech:passkey:v1:[0-9a-f]{64}");
    assertThatThrownBy(() -> store.put("session", "register:1", "challenge", "options"))
        .isInstanceOf(IllegalStateException.class);
    when(redis.getDel(key.getValue())).thenReturn("options", (String) null);
    assertThat(store.take("other", "register:1", "challenge")).isEmpty();
    assertThat(store.take("session", "register:2", "challenge")).isEmpty();
    assertThat(store.take("session", "login", "challenge")).isEmpty();
    assertThat(store.take("session", "register:1", "other")).isEmpty();
    assertThat(store.take("session", "register:1", "challenge")).contains("options");
    assertThat(store.take("session", "register:1", "challenge")).isEmpty();
  }

  @Test
  void missingConfigAndNetworkFailuresFailClosedWithoutCredentialLeakage() {
    assertThatThrownBy(() -> new RedisChallengeStore("").take("s", "login", "c"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new RedisChallengeStore("redis://bad password"))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause()
        .hasMessageNotContaining("password");
    var redis = mock(JedisPooled.class);
    when(redis.getDel(anyString())).thenThrow(new JedisConnectionException("secret"));
    assertThatThrownBy(() -> new RedisChallengeStore(redis).take("s", "login", "c"))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause()
        .hasMessageNotContaining("secret");
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "PASSKEY_TEST_REDIS_URL", matches = ".+")
  void onlyOneOfConcurrentVerificationsCanConsumeAnIssuedChallenge() throws Exception {
    var store = new RedisChallengeStore(System.getenv("PASSKEY_TEST_REDIS_URL"));
    var workers = Executors.newFixedThreadPool(8);
    try {
      String challenge = UUID.randomUUID().toString();
      store.put("s", "login", challenge, "options");
      assertThatThrownBy(() -> store.put("s", "login", challenge, "replacement"))
          .isInstanceOf(IllegalStateException.class);
      assertThat(store.take("other", "login", challenge)).isEmpty();
      Callable<Boolean> take =
          () -> store.take("s", "login", challenge).filter("options"::equals).isPresent();
      var results = workers.invokeAll(IntStream.range(0, 32).mapToObj(i -> take).toList());
      int successes = 0;
      for (var result : results) if (result.get()) successes++;
      assertThat(successes).isOne();
    } finally {
      workers.shutdownNow();
      store.destroy();
    }
  }
}
