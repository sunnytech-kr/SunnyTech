package com.sunnytech.api.account.service;

import com.sunnytech.api.account.dto.AccountTransactionResponse;
import com.sunnytech.api.account.repository.AccountTransactionMapper;
import com.sunnytech.api.account.repository.AccountTransactionMapper.TransactionRow;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.history.HistoryQuery;
import com.sunnytech.api.global.history.PageResponse;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountTransactionService {
  private static final Set<String> TYPES = Set.of("INITIAL_CREDIT", "BUY", "REDEEM", "DIVIDEND");
  private final AccountTransactionMapper mapper;

  AccountTransactionService(AccountTransactionMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public PageResponse<AccountTransactionResponse> findForMember(
      long memberId, String type, HistoryQuery query) {
    if (type != null && !TYPES.contains(type)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    long total = mapper.countByMember(memberId, type, query);
    if (query.offset() >= total) {
      return query.result(List.of(), total);
    }
    var items =
        mapper.findByMember(memberId, type, query).stream()
            .map(AccountTransactionService::toResponse)
            .toList();
    return query.result(items, total);
  }

  private static AccountTransactionResponse toResponse(TransactionRow row) {
    return new AccountTransactionResponse(
        row.transactionId(),
        row.type(),
        row.deltaKrw() > 0 ? "CREDIT" : "DEBIT",
        Math.absExact(row.deltaKrw()),
        row.balanceAfterKrw(),
        row.referenceId(),
        HistoryQuery.inKst(row.createdAt()));
  }
}
