package com.sunnytech.api.passkey.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.member.controller.LoginAttemptLimiter;
import com.sunnytech.api.member.controller.SessionLogin;
import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.member.service.MemberLoginService;
import com.sunnytech.api.passkey.service.PasskeyException;
import com.sunnytech.api.passkey.service.PasskeyService;
import com.yubico.webauthn.exception.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/passkeys")
public class PasskeyController {
  private final PasskeyService passkeys;
  private final MemberLoginService passwords;
  private final SessionLogin sessions;
  private final LoginAttemptLimiter attempts;
  private final LoginAttemptLimiter anonymous = new LoginAttemptLimiter(60);

  PasskeyController(
      PasskeyService passkeys,
      MemberLoginService passwords,
      SessionLogin sessions,
      LoginAttemptLimiter attempts) {
    this.passkeys = passkeys;
    this.passwords = passwords;
    this.sessions = sessions;
    this.attempts = attempts;
  }

  @GetMapping
  ResponseEntity<?> list(@AuthenticationPrincipal MemberLoginResult member) {
    return ok(Map.of("items", passkeys.list(member.memberId())));
  }

  @PostMapping("/registration/options")
  ResponseEntity<?> registrationOptions(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestBody JsonNode body,
      HttpServletRequest request)
      throws IOException {
    confirm(member, body, request);
    return ok(passkeys.startRegistration(member, request.getSession().getId()));
  }

  @PostMapping("/registration/verify")
  ResponseEntity<?> register(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestBody JsonNode body,
      HttpServletRequest request)
      throws IOException, RegistrationFailedException {
    passkeys.finishRegistration(
        member,
        request.getSession().getId(),
        body.path("challenge").textValue(),
        body.get("credential"),
        body.path("name").textValue());
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/{id}")
  ResponseEntity<?> revoke(
      @AuthenticationPrincipal MemberLoginResult member,
      @PathVariable("id") long id,
      @RequestBody JsonNode body,
      HttpServletRequest request) {
    confirm(member, body, request);
    passkeys.revoke(member.memberId(), id);
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/login/options")
  ResponseEntity<?> loginOptions(
      @AuthenticationPrincipal MemberLoginResult member, HttpServletRequest request)
      throws IOException {
    anonymousOnly(member, request, "options");
    return ok(passkeys.startLogin(request.getSession().getId()));
  }

  @PostMapping("/login/verify")
  ResponseEntity<?> login(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestBody JsonNode body,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException, AssertionFailedException {
    anonymousOnly(member, request, "verify");
    var principal =
        passkeys.finishLogin(
            request.getSession().getId(),
            body.path("challenge").textValue(),
            body.get("credential"));
    sessions.establish(principal, request, response);
    return ok(principal);
  }

  private void anonymousOnly(MemberLoginResult member, HttpServletRequest request, String purpose) {
    if (member != null) throw new PasskeyException("ALREADY_AUTHENTICATED");
    passkeys.requireEnabled();
    if (anonymous.reserve(new LoginAttemptLimiter.Key(request.getRemoteAddr(), purpose)) > 0)
      throw new PasskeyException("LOGIN_RATE_LIMITED");
  }

  private void confirm(MemberLoginResult member, JsonNode body, HttpServletRequest request) {
    passkeys.requireEnabled();
    var key = new LoginAttemptLimiter.Key(request.getRemoteAddr(), member.email());
    if (attempts.reserve(key) > 0) throw new PasskeyException("LOGIN_RATE_LIMITED");
    String password = body.path("password").textValue();
    if (password == null || !member.equals(passwords.authenticate(member.email(), password)))
      throw new PasskeyException("INVALID_CREDENTIALS");
    attempts.clear(key);
  }

  private ResponseEntity<?> ok(Object body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  @ExceptionHandler(PasskeyException.class)
  ResponseEntity<?> failed(PasskeyException ex) {
    String code = ex.getMessage();
    int status =
        switch (code) {
          case "INVALID_CREDENTIALS" -> 401;
          case "PASSKEY_UNAVAILABLE" -> 503;
          case "PASSKEY_EXISTS", "ALREADY_AUTHENTICATED" -> 409;
          case "LOGIN_RATE_LIMITED" -> 429;
          default -> 400;
        };
    return ResponseEntity.status(status).body(Map.of("code", code));
  }

  @ExceptionHandler({
    RegistrationFailedException.class,
    AssertionFailedException.class,
    IOException.class,
    IllegalArgumentException.class,
    HttpMessageNotReadableException.class
  })
  ResponseEntity<?> invalid() {
    return failed(new PasskeyException("PASSKEY_INVALID"));
  }

  @ExceptionHandler(IllegalStateException.class)
  ResponseEntity<?> unavailable() {
    return failed(new PasskeyException("PASSKEY_UNAVAILABLE"));
  }
}
