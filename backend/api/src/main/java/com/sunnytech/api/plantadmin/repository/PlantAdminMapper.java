package com.sunnytech.api.plantadmin.repository;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.plantadmin.dto.PlantAdminListResponse;
import com.sunnytech.api.plantadmin.dto.PlantPatch;
import com.sunnytech.api.plantadmin.dto.PlantRegistration;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PlantAdminMapper {
  record Filter(String keyword, String issuance, long offset, int size) {}

  record Counts(long total, long issued) {}

  Counts count(Filter filter);

  List<PlantAdminListResponse.Item> search(Filter filter);

  record State(
      long id,
      LocalDateTime issuedAt,
      String currentVersion,
      Long totalUnits,
      String description,
      Long monthlyCost,
      LocalDateTime updatedAt,
      BigDecimal capacityKw,
      BigDecimal recWeight,
      BigDecimal discountRatePct,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      Long targetInitialPriceKrw) {}

  void insert(
      @Param("key") GeneratedId key,
      @Param("p") PlantRegistration plant,
      @Param("now") LocalDateTime now);

  State lock(@Param("id") long id);

  record Photo(long id, String photoUrl) {}

  Photo photo(@Param("id") long id, @Param("admin") boolean admin);

  void savePhoto(@Param("id") long id, @Param("url") String url);

  void update(@Param("id") long id, @Param("p") PlantPatch patch, @Param("now") LocalDateTime now);

  void supersedeValuations(@Param("id") long id);

  int delete(@Param("id") long id);
}
