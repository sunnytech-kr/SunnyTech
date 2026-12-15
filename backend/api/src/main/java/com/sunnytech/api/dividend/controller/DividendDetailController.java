package com.sunnytech.api.dividend.controller;

import com.sunnytech.api.dividend.dto.DividendDetailResponse;
import com.sunnytech.api.dividend.service.DividendDetailService;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DividendDetailController {
  private static final long MAX_SAFE_ID = 9_007_199_254_740_991L;
  private final DividendDetailService service;

  DividendDetailController(DividendDetailService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/dividends/{dividendId}")
  ResponseEntity<DividendDetailResponse> read(
      @PathVariable String dividendId, @AuthenticationPrincipal MemberLoginResult member) {
    long id;
    try {
      id = Long.parseLong(dividendId);
    } catch (NumberFormatException invalid) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    if (id <= 0 || id > MAX_SAFE_ID) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(service.read(member.memberId(), id));
  }
}
