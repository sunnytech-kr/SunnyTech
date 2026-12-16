package com.sunnytech.api.member.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record MemberSignupRequest(JsonNode email, JsonNode password) {
  @Override
  public String toString() {
    // Spring MVC 요청 로그에는 가입 정보 대신 요청 타입을 출력한다.
    return "MemberSignupRequest";
  }
}
