package com.sunnytech.api.aisearch.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.aisearch.dto.AiSearchResponse;
import com.sunnytech.api.aisearch.service.AiSearchService;
import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
class AiSearchController {
  private final AiSearchService service;

  AiSearchController(AiSearchService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/ai/search")
  AiSearchResponse search(@RequestBody JsonNode request) {
    return service.search(
        request.path("query").textValue(),
        integer(request.path("page"), 0),
        integer(request.path("size"), 20));
  }

  private static int integer(JsonNode value, int defaultValue) {
    if (value.isMissingNode()) return defaultValue;
    if (!value.isIntegralNumber() || !value.canConvertToInt())
      throw new BusinessException(ErrorCode.INVALID_SEARCH_QUERY);
    return value.intValue();
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ErrorResponse> invalid() {
    return ResponseEntity.badRequest()
        .body(new ErrorResponse(ErrorCode.INVALID_SEARCH_QUERY.name(), null));
  }
}
