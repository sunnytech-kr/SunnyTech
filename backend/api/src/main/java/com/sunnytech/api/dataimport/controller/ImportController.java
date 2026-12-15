package com.sunnytech.api.dataimport.controller;

import com.sunnytech.api.dataimport.dto.ImportRequest;
import com.sunnytech.api.dataimport.dto.ImportResponse.Accepted;
import com.sunnytech.api.dataimport.dto.ImportResponse.Result;
import com.sunnytech.api.dataimport.service.ImportService;
import com.sunnytech.api.global.ErrorResponse;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/data/imports")
class ImportController {
  private final ImportService service;

  ImportController(ImportService service) {
    this.service = service;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.ACCEPTED)
  Accepted start(
      @RequestBody ImportRequest body, @AuthenticationPrincipal MemberLoginResult actor) {
    if (actor == null) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    return service.request(actor.memberId(), body);
  }

  @GetMapping("/{importId}")
  ResponseEntity<Result> result(@PathVariable long importId) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(importId));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ErrorResponse> failed() {
    return ResponseEntity.internalServerError()
        .body(new ErrorResponse("INTERNAL_SERVER_ERROR", null));
  }
}
