package com.sunnytech.api.tradingstatus.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

public record PlantTradingStatusRequest(String status, String reason) {
  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static PlantTradingStatusRequest fromJson(JsonNode json) {
    if (!json.isObject() || !json.path("status").isTextual() || !json.path("reason").isTextual()) {
      throw new IllegalArgumentException("status and reason must be JSON strings");
    }
    return new PlantTradingStatusRequest(
        json.get("status").textValue(), json.get("reason").textValue());
  }
}
