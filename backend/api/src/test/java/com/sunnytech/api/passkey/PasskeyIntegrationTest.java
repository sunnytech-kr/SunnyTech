package com.sunnytech.api.passkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:passkeys;MODE=MySQL;DB_CLOSE_DELAY=-1",
      "sunnytech.passkeys.origin=https://example.com",
      "sunnytech.passkeys.rp-id=example.com"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql({"/db/member-login-h2.sql", "/db/migration/V15__member_passkeys.sql"})
class PasskeyIntegrationTest {
  @TestConfiguration
  static class StoreConfig {
    @Bean
    @Primary
    ChallengeStore testChallenges() {
      return new ChallengeStore() {
        private final Map<List<String>, String> rows = new HashMap<>();

        public void put(String s, String p, String c, String value) {
          rows.put(List.of(s, p, c), value);
        }

        public Optional<String> take(String s, String p, String c) {
          return Optional.ofNullable(rows.remove(List.of(s, p, c)));
        }
      };
    }
  }

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;
  private static final String ROOT = "/api/v1/passkeys";
  private static final String PASSWORD = "test-password";
  private static final byte[] ID = {1, 2, 3, 4};
  private MockHttpSession session = new MockHttpSession();

  private JsonNode request(MockHttpServletRequestBuilder builder, Object body, int statusCode)
      throws Exception {
    var csrf =
        mvc.perform(get("/api/v1/csrf").session(session))
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    var token = json.readTree(csrf);
    var result =
        mvc.perform(
                builder
                    .session(session)
                    .header(token.get("headerName").asText(), token.get("token").asText())
                    .contentType("application/json")
                    .content(json.writeValueAsBytes(body)))
            .andExpect(status().is(statusCode))
            .andReturn()
            .getResponse();
    return json.readTree(result.getContentAsByteArray());
  }

  @Test
  void registerLoginAndRevoke() throws Exception {
    jdbc.update(
        "INSERT INTO `member` VALUES(42,?,?, 'USER','ACTIVE')",
        "test@example.com",
        new BCryptPasswordEncoder().encode(PASSWORD));
    var password = Map.of("password", PASSWORD);
    request(
        post("/api/v1/sessions"), Map.of("email", "test@example.com", "password", PASSWORD), 200);
    request(post(ROOT + "/login/options"), Map.of(), 409);
    request(post(ROOT + "/registration/options"), Map.of("password", "wrong"), 401);
    var options = request(post(ROOT + "/registration/options"), password, 200);
    assertThat(options.at("/authenticatorSelection/userVerification").asText())
        .isEqualTo("required");
    assertThat(options.at("/authenticatorSelection/residentKey").asText()).isEqualTo("required");
    var challenge = options.get("challenge").asText();
    var handle = options.at("/user/id").asText();
    var gen = KeyPairGenerator.getInstance("EC");
    gen.initialize(new ECGenParameterSpec("secp256r1"));
    var pair = gen.generateKeyPair();
    var spki = pair.getPublic().getEncoded();
    // EC2 COSE key, P-256, ES256, 32-byte affine coordinates.
    var key =
        concat(
            hex("a5010203262001215820"),
            Arrays.copyOfRange(spki, spki.length - 64, spki.length - 32),
            hex("225820"),
            Arrays.copyOfRange(spki, spki.length - 32, spki.length));
    var auth = concat(authData(0x45, 0), new byte[16], new byte[] {0, 4}, ID, key);
    // CBOR map {fmt: none, attStmt: {}, authData: bytes}
    var attestation =
        concat(
            hex("a363666d74646e6f6e656761747453746d74a068617574684461746158"),
            new byte[] {(byte) auth.length},
            auth);
    var response =
        Map.of(
            "attestationObject",
            encode(attestation),
            "clientDataJSON",
            encode(client("create", challenge)));
    var register =
        Map.of("challenge", challenge, "credential", credential(response), "name", "My device");
    request(post(ROOT + "/registration/verify"), register, 204);
    request(post(ROOT + "/registration/verify"), register, 400);
    var item = request(get(ROOT), Map.of(), 200).at("/items/0");
    assertThat(item.get("name").asText()).isEqualTo("My device");
    assertThat(item.get("createdAt").asText()).endsWith("Z");
    assertThat(
            request(post(ROOT + "/registration/options"), password, 200)
                .at("/excludeCredentials/0/id")
                .asText())
        .isEqualTo(encode(ID));
    session = new MockHttpSession();
    mvc.perform(post(ROOT + "/login/options").session(session)).andExpect(status().isForbidden());
    login(pair, handle, 1, 400);
    String old = session.getId();
    login(pair, handle, 5, 200);
    assertThat(session.getId()).isNotEqualTo(old);
    assertThat(request(get(ROOT), Map.of(), 200).at("/items/0/lastUsedAt").asText()).endsWith("Z");
    request(delete(ROOT + "/" + item.get("id").asLong()), password, 204);
    assertThat(request(get(ROOT), Map.of(), 200).get("items").size()).isZero();
    session = new MockHttpSession();
    login(pair, handle, 5, 400);
  }

  private void login(KeyPair pair, String handle, int flags, int statusCode) throws Exception {
    var options = request(post(ROOT + "/login/options"), Map.of(), 200);
    var challenge = options.path("challenge").asText();
    var data = client("get", challenge);
    var auth = authData(flags, 1);
    Signature sig = Signature.getInstance("SHA256withECDSA");
    sig.initSign(pair.getPrivate());
    sig.update(auth);
    sig.update(hash(data));
    var response =
        Map.of(
            "authenticatorData",
            encode(auth),
            "clientDataJSON",
            encode(data),
            "signature",
            encode(sig.sign()),
            "userHandle",
            handle);
    var result =
        request(
            post(ROOT + "/login/verify"),
            Map.of("challenge", challenge, "credential", credential(response)),
            statusCode);
    if (statusCode == 200) assertThat(result.path("memberId").asLong()).isEqualTo(42);
  }

  private Object credential(Object response) {
    return Map.of(
        "id",
        encode(ID),
        "rawId",
        encode(ID),
        "type",
        "public-key",
        "response",
        response,
        "clientExtensionResults",
        Map.of());
  }

  private byte[] client(String op, String challenge) throws Exception {
    return json.writeValueAsBytes(
        Map.of("type", "webauthn." + op, "origin", "https://example.com", "challenge", challenge));
  }

  private static byte[] authData(int flags, int counter) throws Exception {
    return ByteBuffer.allocate(37)
        .put(hash("example.com".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
        .put((byte) flags)
        .putInt(counter)
        .array();
  }

  private static byte[] hash(byte[] data) throws Exception {
    return MessageDigest.getInstance("SHA-256").digest(data);
  }

  private static String encode(byte[] data) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
  }

  private static byte[] hex(String s) {
    return HexFormat.of().parseHex(s);
  }

  private static byte[] concat(byte[]... fields) {
    var out = new java.io.ByteArrayOutputStream();
    for (byte[] data : fields) out.writeBytes(data);
    return out.toByteArray();
  }
}
