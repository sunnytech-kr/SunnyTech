package com.sunnytech.api.portfolio.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.portfolio.dto.PortfolioSummaryResponse;
import com.sunnytech.api.portfolio.repository.PortfolioSummaryMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PortfolioSummaryService {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private final PortfolioSummaryMapper mapper;

  public PortfolioSummaryService(PortfolioSummaryMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public PortfolioSummaryResponse read(long memberId) {
    var snapshot = mapper.findSnapshot(memberId);
    if (snapshot == null) {
      throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
    }
    // An unpriced holding makes the total unknown. Cash and realized amounts are still known.
    boolean fullyPriced = snapshot.unpricedCount() == 0;
    BigDecimal holdingValue = fullyPriced ? snapshot.holdingsValueKrw() : null;
    BigDecimal assets =
        fullyPriced ? holdingValue.add(BigDecimal.valueOf(snapshot.availableCashKrw())) : null;
    BigDecimal unrealized =
        fullyPriced ? holdingValue.subtract(snapshot.acquisitionCostKrw()) : null;
    BigDecimal totalPnl =
        fullyPriced
            ? snapshot.paidDividendsKrw().add(snapshot.realizedPnlKrw()).add(unrealized)
            : null;
    BigDecimal initial = BigDecimal.valueOf(snapshot.initialCashKrw());
    BigDecimal totalReturn =
        fullyPriced && initial.signum() != 0
            ? assets.subtract(initial).movePointRight(2).divide(initial, 8, RoundingMode.HALF_UP)
            : null;
    return new PortfolioSummaryResponse(
        memberId,
        snapshot.initialCashKrw(),
        snapshot.availableCashKrw(),
        holdingValue,
        assets,
        snapshot.paidDividendsKrw(),
        snapshot.realizedPnlKrw(),
        unrealized,
        totalPnl,
        totalReturn,
        snapshot.valuedAt().atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST));
  }
}
