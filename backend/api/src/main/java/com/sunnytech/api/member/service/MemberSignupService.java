package com.sunnytech.api.member.service;

import com.sunnytech.api.account.repository.AccountMapper;
import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.ledger.repository.LedgerMapper;
import com.sunnytech.api.member.dto.MemberSignupResult;
import com.sunnytech.api.member.repository.MemberRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemberSignupService {
  private static final long INITIAL_CASH_KRW = 10_000_000L;
  private static final long MAX_API_ID = 9_007_199_254_740_991L;

  private final MemberRepository memberRepository;
  private final AccountMapper accountMapper;
  private final LedgerMapper ledgerMapper;

  MemberSignupService(
      MemberRepository memberRepository, AccountMapper accountMapper, LedgerMapper ledgerMapper) {
    this.memberRepository = memberRepository;
    this.accountMapper = accountMapper;
    this.ledgerMapper = ledgerMapper;
  }

  @Transactional
  public MemberSignupResult createMember(String email, String passwordHash) {
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    long memberId = apiId(memberRepository.insert(email, passwordHash, now));
    GeneratedId account = new GeneratedId();
    accountMapper.insertUserAccount(account, memberId, now);
    long accountId = apiId(account.getId());

    // 계좌당 초기 지급은 한 번만 허용하며, 잔액은 원장에 기록한 금액으로 같은 트랜잭션에서 갱신한다.
    GeneratedId event = new GeneratedId();
    ledgerMapper.insertInitialCreditEvent(event, accountId, now);
    ledgerMapper.insertInitialCashEntry(event.getId(), accountId, INITIAL_CASH_KRW, now);
    if (accountMapper.applyInitialCredit(accountId, INITIAL_CASH_KRW, now) != 1) {
      throw new IllegalStateException("The new account did not receive its initial credit");
    }
    return new MemberSignupResult(memberId, accountId, INITIAL_CASH_KRW, INITIAL_CASH_KRW);
  }

  private static long apiId(long id) {
    if (id <= 0 || id > MAX_API_ID) {
      throw new IllegalStateException("Generated ID is outside the API range");
    }
    return id;
  }
}
