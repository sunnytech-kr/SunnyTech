package com.sunnytech.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:imports;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/issuance-h2.sql,classpath:db/import-log.sql",
      "imports.files.rec.rec1=/data/rec.csv",
      "imports.api.rec.enabled=true"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ImportApiTest {
  @org.junit.jupiter.api.AfterEach
  void cleanup() {
    db.update("DELETE FROM operation_log");
    db.update("DELETE FROM member");
  }

  private static final String URL = "/api/v1/admin/data/imports";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper json;

  @org.junit.jupiter.api.BeforeEach
  void actor() {
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES (1,'admin@test.io','ADMIN','ACTIVE')");
  }

  private ObjectNode request() {
    return json.createObjectNode()
        .put("from", "2024-01-01")
        .put("to", "2024-02-01")
        .put("dataSource", "REC")
        .put("importMethod", "API");
  }

  private MockHttpServletRequestBuilder postAsAdmin(ObjectNode body) {
    return authenticate(post(URL), "ADMIN")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body.toString());
  }

  private long queue(ObjectNode body) throws Exception {
    var response =
        mvc.perform(postAsAdmin(body))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andReturn();
    return json.readTree(response.getResponse().getContentAsString()).get("importId").asLong();
  }

  @Test
  void smpNeedsNoAdapterOrServiceKey() throws Exception {
    assertThat(queue(request().put("dataSource", "SMP"))).isPositive();
  }

  @Test
  void concurrentRequestsShareOneActiveRange() throws Exception {
    var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
    var gate = new java.util.concurrent.CountDownLatch(1);
    try {
      var ids = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
      for (int i = 0; i < 4; i++) {
        ids.add(
            pool.submit(
                () -> {
                  gate.await();
                  return queue(request());
                }));
      }
      gate.countDown();
      var unique = new java.util.HashSet<Long>();
      for (var id : ids) unique.add(id.get(10, java.util.concurrent.TimeUnit.SECONDS));
      assertThat(unique).hasSize(1);
      assertThat(db.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class)).isOne();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void duplicateReturnsSameJobUntilTerminal() throws Exception {
    var body = request().put("importMethod", "FILE").put("fileId", "rec1");
    long id = queue(body);
    assertThat(queue(body)).isEqualTo(id);
    assertThat(
            db.queryForObject(
                "SELECT COUNT(*) FROM operation_log WHERE mode='MANUAL' AND member_id=1",
                Integer.class))
        .isEqualTo(1);
    assertThat(
            db.queryForObject(
                "SELECT request_json FROM operation_log WHERE id=?", String.class, id))
        .contains("rec1", "FILE")
        .doesNotContain("/data/");
    mvc.perform(authenticate(get(URL + "/" + id), "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalRecords").value(0));
    db.update(
        "UPDATE operation_log SET status='COMPLETED', active_range_key=NULL,"
            + " result_json=?,completed_at=CURRENT_TIMESTAMP WHERE id=?",
        "{\"insertedRecords\":3,\"totalRecords\":3}",
        id);
    mvc.perform(authenticate(get(URL + "/" + id), "ADMIN"))
        .andExpect(jsonPath("$.insertedRecords").value(3))
        .andExpect(jsonPath("$.completedAt").exists());
    assertThat(queue(request())).isNotEqualTo(id);
  }

  @Test
  void invalidInputsAndUnavailableSource() throws Exception {
    for (var body :
        java.util.List.of(
            request().put("mode", "AUTO"),
            request().put("url", "https://example.org"),
            request().put("dataSource", "WEATHER"),
            request().put("importMethod", "FILE"),
            request().put("importMethod", "FILE").put("fileId", "../secret"),
            request().put("importMethod", "FILE").put("fileId", "unknown"),
            request().put("fileId", "rec1"),
            request().put("from", "bad"))) {
      mvc.perform(postAsAdmin(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    mvc.perform(postAsAdmin(request().put("to", "2024-01-01")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
    mvc.perform(postAsAdmin(request().put("dataSource", "GENERATION")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("DATA_UNAVAILABLE"));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class)).isZero();
  }

  @Test
  void otherOperationsArePrivate() throws Exception {
    db.update(
        "INSERT INTO operation_log(id,operation_type,status) VALUES"
            + " (85,'SETTLEMENT_RUN','QUEUED')");
    mvc.perform(authenticate(get(URL + "/85"), "ADMIN"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("IMPORT_NOT_FOUND"));
    mvc.perform(authenticate(get(URL + "/abc"), "ADMIN")).andExpect(status().isBadRequest());
  }

  @Test
  void adminOnly() throws Exception {
    mvc.perform(post(URL)).andExpect(status().isUnauthorized());
    mvc.perform(authenticate(post(URL), "USER")).andExpect(status().isForbidden());
    mvc.perform(authenticate(get(URL + "/1"), "USER")).andExpect(status().isForbidden());
    mvc.perform(
            postAsAdmin(request())
                .with(
                    r -> {
                      r.removeHeader("X-CSRF-TOKEN");
                      return r;
                    }))
        .andExpect(status().isForbidden());
  }

  private static MockHttpServletRequestBuilder authenticate(
      MockHttpServletRequestBuilder builder, String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            new com.sunnytech.api.member.dto.MemberLoginResult(1, "admin@test.io", role),
            null,
            AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var tokens = new HttpSessionCsrfTokenRepository();
    var token = tokens.generateToken(request);
    tokens.saveToken(token, request, new MockHttpServletResponse());
    new XorCsrfTokenRequestAttributeHandler()
        .handle(request, new MockHttpServletResponse(), () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return builder.session(session).header(masked.getHeaderName(), masked.getToken());
  }
}
