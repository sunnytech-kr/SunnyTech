package com.sunnytech.api.trade.service;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.observability.OperationLog.*;
import com.sunnytech.api.trade.dto.TradeRequest;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import com.sunnytech.api.trade.dto.TradeResponse;
import com.sunnytech.api.trade.repository.TradeMapper;
import com.sunnytech.api.trade.repository.TradeMapper.Account;
import com.sunnytech.api.trade.repository.TradeMapper.Holding;
import com.sunnytech.api.trade.repository.TradeMapper.Plant;
import com.sunnytech.api.trade.repository.TradeMapper.Trade;
import com.sunnytech.api.trade.repository.TradeTransactionFailure;
import com.sunnytech.api.tradingstatus.policy.TradingEligibility;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class TradeService {
  private static final Logger LOGGER = LoggerFactory.getLogger(TradeService.class);
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private static final Holding EMPTY_HOLDING = new Holding(0, 0);

  private final TradeMapper mapper;
  private final TransactionTemplate transaction;

  TradeService(TradeMapper mapper, PlatformTransactionManager transactions) {
    this.mapper = mapper;
    this.transaction = new TransactionTemplate(transactions);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  public Result execute(long memberId, String key, TradeRequest request) {
    var timing = new Timing();
    Outcome result = Outcome.FAILED;
    try {
      Result trade = executeTimed(memberId, key, request, timing);
      result = trade.replayed() ? Outcome.REPLAYED : Outcome.COMMITTED;
      return trade;
    } catch (BusinessException error) {
      if (error.isClientError()) result = Outcome.REJECTED;
      throw error;
    } finally {
      if (request.side() != null)
        timing.finish(request.side() == Side.BUY ? Operation.BUY : Operation.REDEEM, result);
    }
  }

  private Result executeTimed(long memberId, String key, TradeRequest request, Timing timing) {
    String hash = requestHash(request);
    try {
      return executeOrReplayOnConflict(memberId, key, request, hash, timing);
    } catch (TransientDataAccessException
        | RecoverableDataAccessException
        | DataAccessResourceFailureException
        | CannotCreateTransactionException
        | TransactionTimedOutException failure) {
      throw unavailable(failure.getClass().getSimpleName());
    } catch (TransactionSystemException failure) {
      if (TradeTransactionFailure.isRetryable(failure)) {
        throw unavailable(failure.getClass().getSimpleName());
      }
      throw processingFailed(failure.getClass().getSimpleName());
    } catch (DataIntegrityViolationException | ArithmeticException failure) {
      throw processingFailed(failure.getClass().getSimpleName());
    }
  }

  private Result executeOrReplayOnConflict(
      long memberId, String key, TradeRequest request, String hash, Timing timing) {
    try {
      return transaction.execute(status -> executeLocked(memberId, key, request, hash, timing));
    } catch (DuplicateKeyException conflict) {
      // The failed transaction has rolled back. Read the winning response in a new transaction.
      Result replay = transaction.execute(status -> replay(memberId, key, hash));
      if (replay == null) {
        throw processingFailed("duplicate_key_without_matching_trade");
      }
      return replay;
    }
  }

  private Result executeLocked(
      long memberId, String key, TradeRequest request, String hash, Timing timing) {
    Result existing = replay(memberId, key, hash);
    if (existing != null) {
      return existing;
    }
    long plantId = request.plantId();
    Plant plant = timing.lockQuery(() -> mapper.lockPlant(plantId));
    if (plant == null) {
      throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    }
    // Waiting for the plant lock may have let a trade finish on this plant.
    existing = replay(memberId, key, hash);
    if (existing != null) {
      return existing;
    }
    if (plant.issuedAt() == null || plant.currentVersion() == null) {
      throw new BusinessException(ErrorCode.TRADING_SUSPENDED);
    }
    var accountIds = mapper.findAccountIds(memberId, plantId);
    if (accountIds.size() != 2) {
      throw processingFailed("missing_trade_accounts");
    }
    // Lock one PK at a time so execution plans cannot change the acquisition order.
    Account first = timing.lockQuery(() -> mapper.lockAccount(accountIds.get(0)));
    Account second = timing.lockQuery(() -> mapper.lockAccount(accountIds.get(1)));
    if (first == null || second == null || first.kind().equals(second.kind())) {
      throw processingFailed("inconsistent_trade_accounts");
    }
    // The USER row serializes trades by the same member across different plants.
    existing = replay(memberId, key, hash);
    if (existing != null) {
      return existing;
    }
    Holding firstHolding = timing.lockQuery(() -> mapper.lockHolding(plantId, first.id()));
    Holding secondHolding = timing.lockQuery(() -> mapper.lockHolding(plantId, second.id()));
    boolean userFirst = first.kind().equals("USER");
    Account user = userFirst ? first : second;
    Account platform = userFirst ? second : first;
    Holding userHolding = userFirst ? firstHolding : secondHolding;
    Holding platformHolding = userFirst ? secondHolding : firstHolding;
    if (platformHolding == null) {
      throw processingFailed("missing_platform_holding");
    }
    return settle(
        memberId, key, request, hash, plant, user, platform, userHolding, platformHolding);
  }

  private Result settle(
      long memberId,
      String key,
      TradeRequest request,
      String hash,
      Plant plant,
      Account user,
      Account platform,
      Holding currentUserHolding,
      Holding platformHolding) {
    long plantId = request.plantId();
    if (!plant.currentVersion().equals(request.priceVersion())) {
      throw new BusinessException(ErrorCode.PRICE_VERSION_MISMATCH);
    }
    var price = mapper.findPrice(plantId, plant.currentVersion());
    if (price == null) {
      throw processingFailed("missing_current_price");
    }
    LocalDateTime now = mapper.currentUtcTime();
    long sequence = Math.incrementExact(plant.lastTradeSeq());
    verifyExecutionTime(plantId, now, plant);
    if (price.validUntilAt() != null && !now.isBefore(price.validUntilAt())) {
      throw new BusinessException(ErrorCode.PRICE_EXPIRED);
    }
    var permission =
        TradingEligibility.evaluate(
            TradingEligibility.adminStatus(plant.adminStatus(), price.tradingStatus()),
            price.tradingStatus(),
            price.unitPriceKrw(),
            price.effectiveAt(),
            price.validUntilAt(),
            plant.operationStartDate(),
            plant.operationEndDate(),
            now);

    boolean buy = request.side() == Side.BUY;
    if (buy ? !permission.buyable() : !permission.redeemable()) {
      throw new BusinessException(ErrorCode.TRADING_SUSPENDED);
    }

    Holding userHolding = currentUserHolding == null ? EMPTY_HOLDING : currentUserHolding;
    long quantity = request.quantity();
    long amount = tradeAmount(price.unitPriceKrw(), quantity);
    validateFundsAndUnits(buy, quantity, amount, user, platform, userHolding, platformHolding);
    long userCashDelta = buy ? -amount : amount;
    long userUnitDelta = buy ? quantity : -quantity;
    long cost = buy ? amount : allocatedCost(userHolding, quantity);
    long userCostAfter =
        buy
            ? Math.addExact(userHolding.acquisitionCostKrw(), cost)
            : userHolding.acquisitionCostKrw() - cost;
    long userCashAfter = Math.addExact(user.balanceKrw(), userCashDelta);
    long platformCashAfter = Math.subtractExact(platform.balanceKrw(), userCashDelta);
    long userUnitsAfter = Math.addExact(userHolding.quantity(), userUnitDelta);
    long platformUnitsAfter = Math.subtractExact(platformHolding.quantity(), userUnitDelta);
    var trade =
        new Trade(
            0,
            memberId,
            user.id(),
            plantId,
            request.priceVersion(),
            sequence,
            hash,
            request.side(),
            quantity,
            price.unitPriceKrw(),
            amount,
            cost,
            buy ? 0 : amount - cost,
            userCashAfter,
            userUnitsAfter,
            now);

    var tradeId = new GeneratedId();
    mapper.insertTrade(tradeId, trade, key);
    mapper.setTradeSequence(plantId, sequence, now);
    mapper.setBalance(user.id(), userCashAfter, now);
    mapper.setBalance(platform.id(), platformCashAfter, now);
    if (currentUserHolding == null) {
      mapper.insertHolding(plantId, user.id(), userUnitsAfter, userCostAfter, now);
    } else {
      mapper.setHolding(plantId, user.id(), userUnitsAfter, userCostAfter, now);
    }
    mapper.setHolding(
        plantId, platform.id(), platformUnitsAfter, platformHolding.acquisitionCostKrw(), now);

    var event = new GeneratedId();
    mapper.insertEvent(event, tradeId.getId(), request.side(), now);
    mapper.insertCashEntry(event.getId(), user.id(), userCashDelta, userCashAfter, now);
    mapper.insertCashEntry(event.getId(), platform.id(), -userCashDelta, platformCashAfter, now);
    mapper.insertUnitEntry(event.getId(), user.id(), plantId, userUnitDelta, userUnitsAfter, now);
    mapper.insertUnitEntry(
        event.getId(), platform.id(), plantId, -userUnitDelta, platformUnitsAfter, now);
    return new Result(response(tradeId.getId(), trade), false);
  }

  private void verifyExecutionTime(long plantId, LocalDateTime now, Plant plant) {
    // Persist UTC microseconds, and derive dividend effectiveness by truncating to seconds.
    // tradeSeq makes execution order deterministic when multiple trades share that second.
    LocalDateTime previous =
        plant.lastTradeSeq() == 0
            ? plant.issuedAt()
            : mapper.previousExecution(plantId, plant.lastTradeSeq());
    LocalDateTime cutoff = mapper.latestSettlementCutoff(plantId);
    if (previous == null) {
      throw processingFailed("missing_previous_execution");
    }
    if (now == null || now.isBefore(previous) || (cutoff != null && now.isBefore(cutoff))) {
      throw unavailable("database_clock_before_trade_or_cutoff");
    }
  }

  private Result replay(long memberId, String key, String hash) {
    Trade prior = mapper.findTrade(memberId, key);
    if (prior == null) {
      return null;
    }
    if (!prior.requestHash().equals(hash)) {
      throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
    }
    return new Result(response(prior.id(), prior), true);
  }

  private static TradeResponse response(long id, Trade trade) {
    return new TradeResponse(
        id,
        trade.tradeSeq(),
        trade.acquisitionCostKrw(),
        trade.plantId(),
        trade.side(),
        "COMPLETED",
        trade.executedAt().atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST),
        trade.quantity(),
        trade.unitPriceKrw(),
        trade.amountKrw(),
        trade.priceVersion(),
        trade.remainingCashKrw(),
        trade.holdingQuantity(),
        trade.side() == Side.BUY ? null : trade.realizedPnlKrw());
  }

  private static void validateFundsAndUnits(
      boolean buy,
      long quantity,
      long amount,
      Account user,
      Account platform,
      Holding userHolding,
      Holding platformHolding) {
    if (buy && user.balanceKrw() < amount) {
      throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
    }
    if (buy && platformHolding.quantity() < quantity) {
      throw new BusinessException(ErrorCode.INSUFFICIENT_INVENTORY);
    }
    if (!buy && userHolding.quantity() < quantity) {
      throw new BusinessException(ErrorCode.INSUFFICIENT_UNITS);
    }
    if (!buy && platform.balanceKrw() < amount) {
      throw new BusinessException(ErrorCode.INSUFFICIENT_REDEMPTION_FUNDS);
    }
  }

  private static long tradeAmount(long price, long quantity) {
    try {
      return Math.multiplyExact(price, quantity);
    } catch (ArithmeticException overflow) {
      throw new BusinessException(ErrorCode.INVALID_QUANTITY);
    }
  }

  private static long allocatedCost(Holding holding, long quantity) {
    if (quantity == holding.quantity()) {
      return holding.acquisitionCostKrw();
    }
    return BigDecimal.valueOf(holding.acquisitionCostKrw())
        .multiply(BigDecimal.valueOf(quantity))
        .divide(BigDecimal.valueOf(holding.quantity()), 0, RoundingMode.HALF_UP)
        .longValueExact();
  }

  private static String requestHash(TradeRequest request) {
    // Fixed field order and decimal integer representation ignore JSON formatting and field order.
    String normalized =
        request.plantId()
            + "\n"
            + request.side()
            + "\n"
            + request.quantity()
            + "\n"
            + request.priceVersion();
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(normalized.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unsupported) {
      throw new IllegalStateException("SHA-256 is not available", unsupported);
    }
  }

  private static BusinessException unavailable(String category) {
    LOGGER.warn("Trade temporarily unavailable. category={}", category);
    return new BusinessException(ErrorCode.TRADE_TEMPORARILY_UNAVAILABLE);
  }

  private static BusinessException processingFailed(String category) {
    // JDBC exceptions may contain SQL, key values, or connection details.
    LOGGER.error("Trade processing failed. category={}", category);
    return new BusinessException(ErrorCode.TRADE_PROCESSING_FAILED);
  }

  public record Result(TradeResponse trade, boolean replayed) {}
}
