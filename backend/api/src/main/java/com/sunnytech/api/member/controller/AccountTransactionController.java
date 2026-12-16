package com.sunnytech.api.member.controller;

import com.sunnytech.api.account.dto.AccountTransactionResponse;
import com.sunnytech.api.account.service.AccountTransactionService;
import com.sunnytech.api.global.history.HistoryQuery;
import com.sunnytech.api.global.history.PageResponse;
import com.sunnytech.api.member.dto.MemberLoginResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AccountTransactionController {
  private final AccountTransactionService transactions;

  AccountTransactionController(AccountTransactionService transactions) {
    this.transactions = transactions;
  }

  @GetMapping("/api/v1/accounts/me/transactions")
  ResponseEntity<PageResponse<AccountTransactionResponse>> findTransactions(
      @AuthenticationPrincipal MemberLoginResult member,
      @RequestParam(name = "type", required = false) String type,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    var query = HistoryQuery.parse(from, to, page, size);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(transactions.findForMember(member.memberId(), type, query));
  }
}
