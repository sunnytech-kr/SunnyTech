package com.sunnytech.api.settlement.controller;

import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.settlement.dto.SettlementRunResponse;
import com.sunnytech.api.settlement.service.SettlementRunRequestService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SettlementRunRequestController {
  private final SettlementRunRequestService service;

  SettlementRunRequestController(SettlementRunRequestService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/settlements/{plantId}/{month}/runs")
  ResponseEntity<SettlementRunResponse> run(
      @PathVariable long plantId,
      @PathVariable String month,
      @AuthenticationPrincipal MemberLoginResult actor) {
    var result = service.request(plantId, month, actor.memberId());
    return ResponseEntity.status(result.accepted() ? HttpStatus.ACCEPTED : HttpStatus.OK)
        .cacheControl(CacheControl.noStore())
        .body(result.body());
  }
}
