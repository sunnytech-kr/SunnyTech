package com.sunnytech.api.reconciliation.repository;

import java.time.LocalDate;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ReconciliationMapper {
  record Scope(Long plantId, LocalDate month) {}

  record Accounts(long negative, long mismatch) {}

  record Settlements(long secondsMismatch, long pnlMismatch, long amountMismatch, long unpaid) {}

  Accounts accounts(Scope scope);

  long units(Scope scope);

  long events(Scope scope);

  long conservation();

  Settlements settlements(Scope scope);

  long supplies(Scope scope);

  long duplicateTrades(Scope scope);

  long duplicateDividends(Scope scope);
}
