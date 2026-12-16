package com.sunnytech.api.member.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.member.dto.MemberSignupRequest;
import com.sunnytech.api.member.dto.MemberSignupResult;
import com.sunnytech.api.member.service.MemberSignupService;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MemberSignupController {
  private static final String EMAIL_ATOM = "[a-z0-9!#$%&'*+/=?^_`{|}~-]+";
  private static final String DOMAIN_LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
  private static final Pattern EMAIL =
      Pattern.compile(
          EMAIL_ATOM + "(?:\\." + EMAIL_ATOM + ")*@(?:" + DOMAIN_LABEL + "\\.)+" + DOMAIN_LABEL);
  private static final Pattern PASSWORD =
      Pattern.compile("(?=.*[A-Za-z])(?=.*[0-9])(?=.*[^A-Za-z0-9])[!-~]{8,20}");

  private final MemberSignupService signupService;
  private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

  MemberSignupController(MemberSignupService signupService) {
    this.signupService = signupService;
  }

  @PostMapping(value = "/api/v1/members", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  MemberSignupResult signup(@RequestBody MemberSignupRequest request) {
    String email = validateEmail(request.email());
    String password = validatePassword(request.password());
    return signupService.createMember(email, passwordEncoder.encode(password));
  }

  private String validateEmail(JsonNode field) {
    if (field != null && field.isTextual()) {
      String email = field.textValue().strip().toLowerCase(Locale.ROOT);
      if (email.length() <= 255 && email.indexOf('@') <= 64 && EMAIL.matcher(email).matches()) {
        return email;
      }
    }
    throw new BusinessException(ErrorCode.INVALID_EMAIL);
  }

  private String validatePassword(JsonNode field) {
    if (field != null && field.isTextual() && PASSWORD.matcher(field.textValue()).matches()) {
      return field.textValue();
    }
    throw new BusinessException(ErrorCode.INVALID_PASSWORD);
  }
}
