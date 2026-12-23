package com.sunnytech.api.passkey;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import javax.net.ssl.SSLParameters;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import redis.clients.jedis.Connection;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;
import redis.clients.jedis.params.SetParams;

@Component
final class RedisChallengeStore implements ChallengeStore, DisposableBean {
  private final JedisPooled redis;

  @Autowired
  RedisChallengeStore(@Value("${sunnytech.passkeys.redis-url:}") String url) {
    this(url.isBlank() ? null : client(url));
  }

  RedisChallengeStore(JedisPooled redis) {
    this.redis = redis;
  }

  private static JedisPooled client(String url) {
    try {
      URI uri = URI.create(url);
      if (uri.getHost() == null
          || !("redis".equals(uri.getScheme()) || "rediss".equals(uri.getScheme()))) {
        throw new IllegalArgumentException();
      }
      var pool = new GenericObjectPoolConfig<Connection>();
      pool.setMaxWait(Duration.ofSeconds(1));
      var tls = new SSLParameters();
      tls.setEndpointIdentificationAlgorithm("HTTPS");
      return new JedisPooled(pool, uri, 1000, null, tls, null);
    } catch (RuntimeException invalid) {
      // URI parse exceptions may contain credentials.
      throw new IllegalStateException("Invalid passkey Redis configuration");
    }
  }

  @Override
  public void put(String sessionId, String purpose, String challenge, String optionsJson) {
    try {
      String result =
          requireRedis()
              .set(
                  key(sessionId, purpose, challenge),
                  optionsJson,
                  SetParams.setParams().nx().ex(120));
      if (!"OK".equals(result)) throw unavailable();
    } catch (JedisException failure) {
      throw unavailable();
    }
  }

  @Override
  public Optional<String> take(String sessionId, String purpose, String challenge) {
    try {
      return Optional.ofNullable(requireRedis().getDel(key(sessionId, purpose, challenge)));
    } catch (JedisException failure) {
      throw unavailable();
    }
  }

  private JedisPooled requireRedis() {
    if (redis == null) throw unavailable();
    return redis;
  }

  private static IllegalStateException unavailable() {
    return new IllegalStateException("Passkey challenge store unavailable");
  }

  private static String key(String sessionId, String purpose, String challenge) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      digest.update(sessionId.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
      digest.update(purpose.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
      return "sunnytech:passkey:v1:"
          + HexFormat.of().formatHex(digest.digest(challenge.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @Override
  public void destroy() {
    if (redis != null) redis.close();
  }
}
