package com.sunnytech.api.member.controller;

import com.sunnytech.api.account.dto.VirtualAccountResponse;
import com.sunnytech.api.account.service.VirtualAccountService;
import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VirtualAccountController {
  private final VirtualAccountService accounts;

  VirtualAccountController(VirtualAccountService accounts) {
    this.accounts = accounts;
  }

  @GetMapping("/api/v1/accounts/me")
  ResponseEntity<VirtualAccountResponse> currentAccount(
      @AuthenticationPrincipal MemberLoginResult member) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(accounts.findForMember(member.memberId()));
  }
}
