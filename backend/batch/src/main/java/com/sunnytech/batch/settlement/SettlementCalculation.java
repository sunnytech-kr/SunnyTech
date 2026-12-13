package com.sunnytech.batch.settlement;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class SettlementCalculation {
  private static final int SCALE = 12;
  private static final BigDecimal ZERO = BigDecimal.ZERO;

  record Rate(BigDecimal generation, BigDecimal smp) {}

  record Change(LocalDateTime at, long sequence, long account, long quantity) {}

  record Allocation(
      long account,
      long unitSeconds,
      BigDecimal smp,
      BigDecimal rec,
      BigDecimal cost,
      long scheduled) {
    BigDecimal pnl() {
      return smp.add(rec).subtract(cost);
    }
  }

  record Result(
      BigDecimal generation,
      long smp,
      BigDecimal recQuantity,
      BigDecimal recPrice,
      long rec,
      long cost,
      long income,
      BigDecimal factor,
      long platformAmount,
      long remainder,
      Allocation platform,
      List<Allocation> users) {}

  private record Hour(
      long seconds,
      BigDecimal generationSeconds,
      BigDecimal smpSeconds,
      Map<Long, Long> unitSeconds) {}

  private record Amounts(BigDecimal smp, BigDecimal rec, BigDecimal cost) {
    private static final Amounts EMPTY = new Amounts(ZERO, ZERO, ZERO);

    Amounts add(Amounts other) {
      return new Amounts(smp.add(other.smp), rec.add(other.rec), cost.add(other.cost));
    }

    Amounts subtract(Amounts other) {
      return new Amounts(
          smp.subtract(other.smp), rec.subtract(other.rec), cost.subtract(other.cost));
    }

    Amounts multiply(BigDecimal factor) {
      return new Amounts(smp.multiply(factor), rec.multiply(factor), cost.multiply(factor));
    }

    Amounts display(BigDecimal denominator) {
      return new Amounts(
          smp.divide(denominator, SCALE, RoundingMode.DOWN),
          rec.divide(denominator, SCALE, RoundingMode.DOWN),
          cost.divide(denominator, SCALE, RoundingMode.DOWN));
    }

    BigDecimal pnl() {
      return smp.add(rec).subtract(cost);
    }
  }

  private static final class Totals {
    long unitSeconds;
    Amounts numerator = Amounts.EMPTY;

    Allocation allocation(
        long account,
        Amounts display,
        BigDecimal denominator,
        BigDecimal pool,
        BigDecimal positive) {
      BigDecimal eligible = numerator.pnl().max(ZERO);
      BigDecimal payout =
          positive.compareTo(pool.multiply(denominator)) > 0
              ? eligible.multiply(pool).divide(positive, 0, RoundingMode.DOWN)
              : eligible.divide(denominator, 0, RoundingMode.DOWN);
      return new Allocation(
          account, unitSeconds, display.smp, display.rec, display.cost, payout.longValueExact());
    }
  }

  Result calculate(
      LocalDateTime start,
      LocalDateTime end,
      long fullMonthSeconds,
      long platformAccount,
      long issuedUnits,
      long monthlyCost,
      BigDecimal recWeight,
      BigDecimal recPrice,
      Map<LocalDateTime, Rate> rates,
      List<Change> changes) {
    long duration = seconds(start, end);
    if (duration <= 0 || issuedUnits <= 0) {
      throw new IllegalArgumentException("Invalid settlement duration or issued units");
    }
    var holdings = new TreeMap<Long, Long>();
    holdings.put(platformAccount, issuedUnits);
    var ordered =
        changes.stream()
            .sorted(java.util.Comparator.comparing(Change::at).thenComparingLong(Change::sequence))
            .toList();
    var hours = new ArrayList<Hour>();
    BigDecimal generationSeconds = ZERO;
    BigDecimal smpSeconds = ZERO;
    int next = 0;
    for (LocalDateTime at = start; at.isBefore(end); ) {
      LocalDateTime hour = at.truncatedTo(ChronoUnit.HOURS);
      LocalDateTime limit = hour.plusHours(1).isBefore(end) ? hour.plusHours(1) : end;
      while (next < ordered.size() && !ordered.get(next).at().isAfter(at)) {
        next = applyTrade(ordered, next, holdings, platformAccount);
      }
      Rate rate = rates.get(hour);
      if (rate == null) {
        throw new IllegalStateException("Missing required generation or SMP");
      }
      long hourSeconds = seconds(at, limit);
      BigDecimal hourlyGeneration = rate.generation.multiply(BigDecimal.valueOf(hourSeconds));
      BigDecimal hourlySmp = hourlyGeneration.multiply(rate.smp);
      BigDecimal hoursTotal =
          BigDecimal.valueOf(issuedUnits).multiply(BigDecimal.valueOf(hourSeconds));
      var weights = new TreeMap<Long, Long>();
      LocalDateTime interval = at;
      while (next < ordered.size() && ordered.get(next).at().isBefore(limit)) {
        LocalDateTime changeAt = ordered.get(next).at();
        addWeights(holdings, weights, seconds(interval, changeAt));
        next = applyTrade(ordered, next, holdings, platformAccount);
        interval = changeAt;
      }
      addWeights(holdings, weights, seconds(interval, limit));
      long totalWeight = weights.values().stream().reduce(0L, Math::addExact);
      if (hoursTotal.compareTo(BigDecimal.valueOf(totalWeight)) != 0) {
        throw new SettlementReconciliationException("Share-second reconciliation failed");
      }
      hours.add(new Hour(hourSeconds, hourlyGeneration, hourlySmp, weights));
      generationSeconds = generationSeconds.add(hourlyGeneration);
      smpSeconds = smpSeconds.add(hourlySmp);
      at = limit;
    }

    BigDecimal generation = divide(generationSeconds, 3600);
    BigDecimal recQuantitySeconds = generationSeconds.movePointLeft(3).multiply(recWeight);
    BigDecimal recQuantity = divide(recQuantitySeconds, 3600);
    long smp = money(smpSeconds, 3600);
    long rec = money(recQuantitySeconds.multiply(recPrice), 3600);
    long cost =
        money(
            BigDecimal.valueOf(monthlyCost).multiply(BigDecimal.valueOf(duration)),
            fullMonthSeconds);
    long income = Math.max(0, Math.subtractExact(Math.addExact(smp, rec), cost));
    var totals = new TreeMap<Long, Totals>();
    totals.put(platformAccount, new Totals());
    // Every account carries a numerator over the same denominator until the payout floor.
    BigDecimal absoluteSmp =
        hours.stream().map(hour -> hour.smpSeconds.abs()).reduce(ZERO, BigDecimal::add);
    BigDecimal smpBase = absoluteSmp.signum() == 0 ? BigDecimal.ONE : absoluteSmp;
    BigDecimal recBase = generationSeconds.signum() == 0 ? BigDecimal.ONE : generationSeconds;
    BigDecimal durationBase = BigDecimal.valueOf(duration);
    BigDecimal smpScale = BigDecimal.valueOf(3600);
    BigDecimal hourBase = commonHourSeconds(hours);
    BigDecimal denominator =
        smpScale
            .multiply(smpBase)
            .multiply(recBase)
            .multiply(durationBase)
            .multiply(hourBase)
            .multiply(BigDecimal.valueOf(issuedUnits));
    BigDecimal smpAdjustment = BigDecimal.valueOf(smp).multiply(smpScale).subtract(smpSeconds);
    BigDecimal smpMultiplier = recBase.multiply(durationBase);
    BigDecimal recMultiplier =
        smpScale.multiply(smpBase).multiply(durationBase).multiply(BigDecimal.valueOf(rec));
    BigDecimal costMultiplier =
        smpScale.multiply(smpBase).multiply(recBase).multiply(BigDecimal.valueOf(cost));
    for (Hour hour : hours) {
      BigDecimal hourSeconds = BigDecimal.valueOf(hour.seconds);
      Amounts hourlyNumerator =
          new Amounts(
                  hour.smpSeconds
                      .multiply(smpBase)
                      .add(smpAdjustment.multiply(hour.smpSeconds.abs()))
                      .multiply(smpMultiplier),
                  hour.generationSeconds.multiply(recMultiplier),
                  hourSeconds.multiply(costMultiplier))
              .multiply(hourBase.divide(hourSeconds));
      for (var entry : hour.unitSeconds.entrySet()) {
        long weight = entry.getValue();
        var account = totals.computeIfAbsent(entry.getKey(), ignored -> new Totals());
        account.unitSeconds = Math.addExact(account.unitSeconds, weight);
        account.numerator =
            account.numerator.add(hourlyNumerator.multiply(BigDecimal.valueOf(weight)));
      }
    }
    Amounts monthly =
        new Amounts(BigDecimal.valueOf(smp), BigDecimal.valueOf(rec), BigDecimal.valueOf(cost));
    Amounts reconciled =
        totals.values().stream().map(t -> t.numerator).reduce(Amounts.EMPTY, Amounts::add);
    Amounts discrepancy = reconciled.subtract(monthly.multiply(denominator));
    if (discrepancy.smp.signum() != 0
        || discrepancy.rec.signum() != 0
        || discrepancy.cost.signum() != 0) {
      throw new SettlementReconciliationException("P&L reconciliation failed");
    }
    BigDecimal positive =
        totals.values().stream()
            .map(t -> t.numerator.pnl().max(ZERO))
            .reduce(ZERO, BigDecimal::add);
    BigDecimal pool = BigDecimal.valueOf(income);
    BigDecimal poolNumerator = pool.multiply(denominator);
    BigDecimal factor =
        income == 0 || positive.signum() == 0
            ? ZERO
            : positive.compareTo(poolNumerator) <= 0
                ? BigDecimal.ONE
                : poolNumerator.divide(positive, 24, RoundingMode.DOWN);

    // The database stores scale-12 components. Settle their residual once per month without
    // letting the rounded display values change the amount scheduled for any recipient.
    long residualAccount =
        totals.descendingMap().entrySet().stream()
            .filter(entry -> entry.getValue().unitSeconds > 0)
            .findFirst()
            .orElseThrow()
            .getKey();
    Amounts remaining = monthly;
    var allocations = new TreeMap<Long, Allocation>();
    for (var entry : totals.entrySet()) {
      long account = entry.getKey();
      var total = entry.getValue();
      Amounts display =
          account == residualAccount ? remaining : total.numerator.display(denominator);
      allocations.put(account, total.allocation(account, display, denominator, pool, positive));
      remaining = remaining.subtract(display);
    }
    Allocation platform = allocations.remove(platformAccount);
    var users = allocations.values().stream().filter(a -> a.unitSeconds > 0).toList();
    long scheduled = users.stream().map(Allocation::scheduled).reduce(0L, Math::addExact);
    long remainder = Math.subtractExact(income, Math.addExact(platform.scheduled, scheduled));
    if (remainder < 0) {
      throw new SettlementReconciliationException("Distribution reconciliation failed");
    }
    return new Result(
        generation,
        smp,
        recQuantity,
        recPrice,
        rec,
        cost,
        income,
        factor,
        platform.scheduled,
        remainder,
        platform,
        users);
  }

  private static BigDecimal commonHourSeconds(List<Hour> hours) {
    BigInteger common = BigInteger.ONE;
    for (long seconds : hours.stream().mapToLong(Hour::seconds).distinct().toArray()) {
      BigInteger value = BigInteger.valueOf(seconds);
      common = common.divide(common.gcd(value)).multiply(value);
    }
    return new BigDecimal(common);
  }

  private static int applyTrade(
      List<Change> changes, int next, Map<Long, Long> holdings, long platformAccount) {
    Change first = changes.get(next);
    long net = 0;
    int legs = 0;
    boolean hasPlatform = false;
    while (next < changes.size() && changes.get(next).sequence == first.sequence) {
      Change change = changes.get(next++);
      if (!change.at.equals(first.at)) {
        throw new SettlementReconciliationException("Trade time mismatch");
      }
      long quantity = Math.addExact(holdings.getOrDefault(change.account, 0L), change.quantity);
      if (quantity < 0) {
        throw new SettlementReconciliationException("Negative historical holding");
      }
      if (quantity == 0) {
        holdings.remove(change.account);
      } else {
        holdings.put(change.account, quantity);
      }
      net = Math.addExact(net, change.quantity);
      legs++;
      hasPlatform |= change.account == platformAccount;
    }
    if (net != 0 || legs != 2 || !hasPlatform) {
      throw new SettlementReconciliationException("Trade share ledger did not balance");
    }
    return next;
  }

  private static void addWeights(Map<Long, Long> holdings, Map<Long, Long> weights, long seconds) {
    if (seconds == 0) {
      return;
    }
    holdings.forEach(
        (account, quantity) ->
            weights.merge(account, Math.multiplyExact(quantity, seconds), Math::addExact));
  }

  private static long seconds(LocalDateTime start, LocalDateTime end) {
    return ChronoUnit.SECONDS.between(start, end);
  }

  private static BigDecimal divide(BigDecimal value, long divisor) {
    return value.divide(BigDecimal.valueOf(divisor), SCALE, RoundingMode.HALF_UP);
  }

  private static long money(BigDecimal numerator, long denominator) {
    return numerator
        .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_UP)
        .longValueExact();
  }
}
