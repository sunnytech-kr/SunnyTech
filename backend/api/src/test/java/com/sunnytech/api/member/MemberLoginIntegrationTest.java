package com.sunnytech.api.member;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:login;MODE=MySQL",
      "sunnytech.security.allowed-origins=http://localhost:5173"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql("/db/member-login-h2.sql")
class MemberLoginIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;

  @Test
  void loginRotatesSessionAndPersistsAuthentication() throws Exception {
    String body = "{\"email\":\"login@example.com\",\"password\":\"Example123!\"}";
    jdbc.update(
        "INSERT INTO `member` (id, email, password_hash, role, status) VALUES (?, ?, ?, ?, ?)",
        42L,
        "login@example.com",
        new BCryptPasswordEncoder().encode("Example123!"),
        "USER",
        "ACTIVE");
    var csrf = mvc.perform(get("/api/v1/csrf")).andExpect(status().isOk()).andReturn();
    var token = json.readTree(csrf.getResponse().getContentAsString());
    var session = (MockHttpSession) csrf.getRequest().getSession(false);
    String oldId = session.getId();
    mvc.perform(
            post("/api/v1/sessions")
                .session(session)
                .contentType("application/json")
                .header(token.path("headerName").asText(), token.path("token").asText())
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.memberId").value(42))
        .andExpect(jsonPath("$.email").value("login@example.com"))
        .andExpect(jsonPath("$.role").value("USER"));
    org.assertj.core.api.Assertions.assertThat(session.getId()).isNotEqualTo(oldId);
    org.assertj.core.api.Assertions.assertThat(session.getAttribute("SPRING_SECURITY_CONTEXT"))
        .isNotNull();
    mvc.perform(
            post("/api/v1/sessions")
                .session(session)
                .contentType("application/json")
                .header(token.path("headerName").asText(), token.path("token").asText())
                .content(body))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectsLoginWithoutCsrf() throws Exception {
    mvc.perform(post("/api/v1/sessions").contentType("application/json").content("{}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INVALID_CSRF_TOKEN"));
  }

  @Test
  void rejectsMalformedJsonWithStableErrorCode() throws Exception {
    var csrf = mvc.perform(get("/api/v1/csrf")).andExpect(status().isOk()).andReturn();
    var token = json.readTree(csrf.getResponse().getContentAsString());
    var session = (MockHttpSession) csrf.getRequest().getSession(false);
    mvc.perform(
            post("/api/v1/sessions")
                .session(session)
                .contentType("application/json")
                .header(token.path("headerName").asText(), token.path("token").asText())
                .content("{\"email\":\"login@example.com\",\"email\":\"other@example.com\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void rejectsInvalidCredentialsAndLimitsRepeatedAttempts() throws Exception {
    var csrf = mvc.perform(get("/api/v1/csrf")).andExpect(status().isOk()).andReturn();
    var token = json.readTree(csrf.getResponse().getContentAsString());
    var session = (MockHttpSession) csrf.getRequest().getSession(false);
    String body = "{\"email\":\"missing@example.com\",\"password\":\"Example123!\"}";
    for (int attempt = 0; attempt < 5; attempt++) {
      mvc.perform(
              post("/api/v1/sessions")
                  .session(session)
                  .contentType("application/json")
                  .header(token.path("headerName").asText(), token.path("token").asText())
                  .content(body))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }
    mvc.perform(
            post("/api/v1/sessions")
                .session(session)
                .contentType("application/json")
                .header(token.path("headerName").asText(), token.path("token").asText())
                .content(body))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.code").value("LOGIN_RATE_LIMITED"));
    org.assertj.core.api.Assertions.assertThat(session.getAttribute("SPRING_SECURITY_CONTEXT"))
        .isNull();
  }

  @Test
  void allowsCredentialedCorsOnlyForConfiguredOrigin() throws Exception {
    mvc.perform(
            options("/api/v1/sessions")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Content-Type,X-CSRF-TOKEN"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
        .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    mvc.perform(
            options("/api/v1/sessions")
                .header("Origin", "https://unconfigured.example")
                .header("Access-Control-Request-Method", "POST"))
        .andExpect(status().isForbidden());
  }
}
