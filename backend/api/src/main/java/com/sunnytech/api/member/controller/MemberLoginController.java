package com.sunnytech.api.member.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.member.dto.MemberLoginRequest;
import com.sunnytech.api.member.service.MemberLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MemberLoginController {
  private final MemberLoginService loginService;
  private final LoginAttemptLimiter attempts;
  private final SessionLogin sessionLogin;

  MemberLoginController(
      MemberLoginService loginService, LoginAttemptLimiter attempts, SessionLogin sessionLogin) {
    this.loginService = loginService;
    this.attempts = attempts;
    this.sessionLogin = sessionLogin;
  }

  @GetMapping("/api/v1/csrf")
  ResponseEntity<CsrfResponse> csrf(CsrfToken token) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new CsrfResponse(token.getHeaderName(), token.getToken()));
  }

  @PostMapping(value = "/api/v1/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<?> login(
      @RequestBody MemberLoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    String email = loginService.normalizeEmail(readText(body.email()));
    if (email.length() > 255) {
      return invalidCredentials();
    }
    var key = new LoginAttemptLimiter.Key(request.getRemoteAddr(), email);
    long retryAfter = attempts.reserve(key);
    if (retryAfter > 0) {
      return ResponseEntity.status(429)
          .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter))
          .body(new LoginError("LOGIN_RATE_LIMITED"));
    }

    var member = loginService.authenticate(email, readText(body.password()));
    if (member == null) {
      return invalidCredentials();
    }

    sessionLogin.establish(member, request, response);
    attempts.clear(key);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(member);
  }

  private static ResponseEntity<LoginError> invalidCredentials() {
    return ResponseEntity.status(401).body(new LoginError("INVALID_CREDENTIALS"));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<LoginError> invalidRequest() {
    return ResponseEntity.badRequest().body(new LoginError("INVALID_REQUEST"));
  }

  private static String readText(JsonNode field) {
    return field != null && field.isTextual() ? field.textValue() : "";
  }

  record LoginError(String code) {}

  record CsrfResponse(String headerName, String token) {
    @Override
    public String toString() {
      return "CsrfResponse";
    }
  }
}
