package com.sunnytech.api.reconciliation.service;

import com.sunnytech.api.reconciliation.dto.ReconciliationResponse;
import com.sunnytech.api.reconciliation.dto.ReconciliationResponse.Checks;
import com.sunnytech.api.reconciliation.repository.ReconciliationMapper;
import com.sunnytech.api.reconciliation.repository.ReconciliationMapper.Scope;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconciliationService {
  private final ReconciliationMapper mapper;

  public ReconciliationService(ReconciliationMapper mapper) {
    this.mapper = mapper;
  }

  // 원장과 잔액은 거래 한 건으로 함께 변경되므로 모든 검사는 같은 스냅샷을 읽는다.
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ReconciliationResponse read(Long plantId, YearMonth month) {
    var scope = new Scope(plantId, month == null ? null : month.atDay(1));
    var checkedAt = OffsetDateTime.now(ZoneOffset.ofHours(9));
    var accounts = mapper.accounts(scope);
    var settlements = mapper.settlements(scope);
    var checks =
        new Checks(
            accounts.negative(),
            accounts.mismatch(),
            mapper.units(scope),
            mapper.events(scope),
            mapper.conservation(),
            settlements.secondsMismatch(),
            settlements.pnlMismatch(),
            mapper.supplies(scope),
            mapper.duplicateTrades(scope),
            mapper.duplicateDividends(scope),
            settlements.amountMismatch(),
            settlements.unpaid());
    return new ReconciliationResponse(checks.passed() ? "PASS" : "FAIL", checkedAt, checks);
  }
}
