package com.sunnytech.api.member.controller;

import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CurrentMemberController {
  @GetMapping("/api/v1/members/me")
  ResponseEntity<MemberLoginResult> currentMember(
      @AuthenticationPrincipal MemberLoginResult member) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(member);
  }
}
