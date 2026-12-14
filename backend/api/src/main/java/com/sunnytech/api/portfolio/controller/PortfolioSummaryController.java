package com.sunnytech.api.portfolio.controller;

import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.portfolio.dto.PortfolioSummaryResponse;
import com.sunnytech.api.portfolio.service.PortfolioSummaryService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PortfolioSummaryController {
  private final PortfolioSummaryService portfolio;

  PortfolioSummaryController(PortfolioSummaryService portfolio) {
    this.portfolio = portfolio;
  }

  @GetMapping("/api/v1/portfolio")
  ResponseEntity<PortfolioSummaryResponse> read(@AuthenticationPrincipal MemberLoginResult member) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(portfolio.read(member.memberId()));
  }
}
