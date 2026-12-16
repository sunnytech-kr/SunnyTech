package com.sunnytech.api.ledger.repository;

import com.sunnytech.api.global.GeneratedId;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface LedgerMapper {
  void insertInitialCreditEvent(
      @Param("key") GeneratedId key,
      @Param("accountId") long accountId,
      @Param("now") LocalDateTime now);

  void insertInitialCashEntry(
      @Param("eventId") long eventId,
      @Param("accountId") long accountId,
      @Param("amountKrw") long amountKrw,
      @Param("now") LocalDateTime now);
}
