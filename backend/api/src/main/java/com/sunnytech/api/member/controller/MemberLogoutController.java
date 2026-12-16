package com.sunnytech.api.member.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MemberLogoutController {
  private final SecurityContextLogoutHandler sessionLogout = new SecurityContextLogoutHandler();
  private final CookieClearingLogoutHandler cookieLogout =
      new CookieClearingLogoutHandler("JSESSIONID");

  @DeleteMapping("/api/v1/sessions/current")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(
      HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
    sessionLogout.logout(request, response, authentication);
    cookieLogout.logout(request, response, authentication);
  }
}
