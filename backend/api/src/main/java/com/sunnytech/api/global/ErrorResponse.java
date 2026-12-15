package com.sunnytech.api.global;

import com.fasterxml.jackson.annotation.JsonInclude;

public record ErrorResponse(
    String code, @JsonInclude(JsonInclude.Include.NON_NULL) String message) {}
