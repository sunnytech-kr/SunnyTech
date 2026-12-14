package com.sunnytech.api.portfolio.controller;

import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.portfolio.dto.HoldingsResponse;
import com.sunnytech.api.portfolio.service.HoldingService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HoldingController {
  private final HoldingService holdings;

  HoldingController(HoldingService holdings) {
    this.holdings = holdings;
  }

  @GetMapping("/api/v1/portfolio/holdings")
  ResponseEntity<HoldingsResponse> findHoldings(@AuthenticationPrincipal MemberLoginResult member) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(holdings.findForMember(member.memberId()));
  }
}
