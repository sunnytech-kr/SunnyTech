package com.sunnytech.api.account.repository;

import com.sunnytech.api.global.history.HistoryQuery;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AccountTransactionMapper {
  long countByMember(
      @Param("memberId") long memberId,
      @Param("type") String type,
      @Param("query") HistoryQuery query);

  List<TransactionRow> findByMember(
      @Param("memberId") long memberId,
      @Param("type") String type,
      @Param("query") HistoryQuery query);

  record TransactionRow(
      long transactionId,
      String type,
      long deltaKrw,
      long balanceAfterKrw,
      long referenceId,
      LocalDateTime createdAt) {}
}
