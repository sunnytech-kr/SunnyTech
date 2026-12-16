package com.sunnytech.api.account.service;

import com.sunnytech.api.account.dto.VirtualAccountResponse;
import com.sunnytech.api.account.repository.AccountMapper;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VirtualAccountService {
  private final AccountMapper accounts;

  VirtualAccountService(AccountMapper accounts) {
    this.accounts = accounts;
  }

  @Transactional(readOnly = true)
  public VirtualAccountResponse findForMember(long memberId) {
    var account = accounts.findUserAccount(memberId);
    if (account == null) {
      throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
    }
    return account;
  }
}
