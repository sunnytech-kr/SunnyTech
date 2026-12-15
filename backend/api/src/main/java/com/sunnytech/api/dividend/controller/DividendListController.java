package com.sunnytech.api.dividend.controller;

import com.sunnytech.api.dividend.dto.DividendListResponse;
import com.sunnytech.api.dividend.service.DividendListService;
import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DividendListController {
  private final DividendListService dividends;

  DividendListController(DividendListService dividends) {
    this.dividends = dividends;
  }

  @GetMapping("/api/v1/dividends")
  ResponseEntity<DividendListResponse> list(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestParam(required = false) String plantId,
      @RequestParam(required = false) String fromMonth,
      @RequestParam(required = false) String toMonth,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(dividends.find(member.memberId(), plantId, fromMonth, toMonth, status, page, size));
  }
}
