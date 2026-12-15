package com.sunnytech.api.account.repository;

import com.sunnytech.api.account.dto.VirtualAccountResponse;
import com.sunnytech.api.global.GeneratedId;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AccountMapper {
  VirtualAccountResponse findUserAccount(@Param("memberId") long memberId);

  void insertUserAccount(
      @Param("key") GeneratedId key,
      @Param("memberId") long memberId,
      @Param("now") LocalDateTime now);

  int applyInitialCredit(
      @Param("accountId") long accountId,
      @Param("amountKrw") long amountKrw,
      @Param("now") LocalDateTime now);
}
