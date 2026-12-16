package com.sunnytech.api.member.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record MemberLoginRequest(JsonNode email, JsonNode password) {
  @Override
  public String toString() {
    return "MemberLoginRequest";
  }
}
