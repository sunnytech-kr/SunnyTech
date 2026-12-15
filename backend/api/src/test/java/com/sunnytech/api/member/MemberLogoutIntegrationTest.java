package com.sunnytech.api.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:logout;MODE=MySQL",
      "sunnytech.security.allowed-origins=https://localhost:5173"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class MemberLogoutIntegrationTest {
  private static final String PATH = "/api/v1/sessions/current";
  private static final String ORIGIN = "https://localhost:5173";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  @ParameterizedTest
  @ValueSource(strings = {"USER", "ADMIN"})
  @Sql("/db/member-login-h2.sql")
  void loginSessionIdentifiesCurrentMemberUntilLogout(String role) throws Exception {
    String email = "logout@example.com";
    String password = "Example123!";
    jdbc.update(
        "INSERT INTO `member` (id, email, password_hash, role, status) VALUES (?, ?, ?, ?, ?)",
        1L,
        email,
        new BCryptPasswordEncoder().encode(password),
        role,
        "ACTIVE");
    var csrf = mvc.perform(get("/api/v1/csrf")).andExpect(status().isOk()).andReturn();
    var loginToken = json.readTree(csrf.getResponse().getContentAsString());
    var session = (MockHttpSession) csrf.getRequest().getSession(false);
    mvc.perform(
            post("/api/v1/sessions")
                .session(session)
                .contentType("application/json")
                .header(loginToken.path("headerName").asText(), loginToken.path("token").asText())
                .content(
                    json.createObjectNode()
                        .put("email", email)
                        .put("password", password)
                        .toString()))
        .andExpect(status().isOk());

    mvc.perform(get("/api/v1/members/me").session(session))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.memberId").value(1))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.role").value(role));

    var refreshed =
        mvc.perform(get("/api/v1/csrf").session(session)).andExpect(status().isOk()).andReturn();
    var logoutToken = json.readTree(refreshed.getResponse().getContentAsString());
    String oldSessionId = session.getId();
    mvc.perform(
            delete(PATH)
                .session(session)
                .header(
                    logoutToken.path("headerName").asText(), logoutToken.path("token").asText()))
        .andExpect(status().isNoContent());

    assertThat(session.isInvalid()).isTrue();
    mvc.perform(delete(PATH).cookie(new Cookie("JSESSIONID", oldSessionId)))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/members/me").cookie(new Cookie("JSESSIONID", oldSessionId)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  }

  @Test
  void currentMemberRequiresSession() throws Exception {
    mvc.perform(get("/api/v1/members/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"USER", "ADMIN"})
  void logoutInvalidatesTheSessionAndExpiresItsCookie(String role) throws Exception {
    MockHttpSession session = authenticatedSession(role);
    HttpSessionCsrfTokenRepository csrf = new HttpSessionCsrfTokenRepository();
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setSession(session);
    var token = csrf.generateToken(request);
    var response = new MockHttpServletResponse();
    csrf.saveToken(token, request, response);
    // Match the masked token supplied by GET /api/v1/csrf in the login branch.
    new XorCsrfTokenRequestAttributeHandler().handle(request, response, () -> token);
    var maskedToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());

    mvc.perform(
            delete("/sunnytech" + PATH)
                .contextPath("/sunnytech")
                .session(session)
                .secure(true)
                .header(maskedToken.getHeaderName(), maskedToken.getToken()))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""))
        .andExpect(header().string("Set-Cookie", startsWith("JSESSIONID=;")))
        .andExpect(cookie().maxAge("JSESSIONID", 0))
        .andExpect(cookie().path("JSESSIONID", "/sunnytech"))
        .andExpect(cookie().secure("JSESSIONID", true));

    assertThat(session.isInvalid()).isTrue();
  }

  @Test
  void anonymousRequestReturnsUnauthorizedWithoutCreatingASession() throws Exception {
    var response =
        mvc.perform(delete(PATH))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
            .andReturn();
    assertThat(response.getRequest().getSession(false)).isNull();
  }

  @Test
  void missingCsrfTokenLeavesTheAuthenticatedSessionIntact() throws Exception {
    MockHttpSession session = authenticatedSession("USER");
    mvc.perform(delete(PATH).session(session))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INVALID_CSRF_TOKEN"));
    assertThat(session.isInvalid()).isFalse();
  }

  @Test
  void configuredFrontendCanSendCredentialedLogoutRequests() throws Exception {
    mvc.perform(
            options(PATH)
                .header("Origin", ORIGIN)
                .header("Access-Control-Request-Method", "DELETE")
                .header("Access-Control-Request-Headers", "X-CSRF-TOKEN"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
        .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
  }

  private static MockHttpSession authenticatedSession(String role) {
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            "member", null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(authentication));
    return session;
  }
}
