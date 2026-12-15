package com.sunnytech.api.plantadmin.repository;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.plantadmin.dto.PlantPatch;
import com.sunnytech.api.plantadmin.dto.PlantRegistration;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PlantAdminMapper {
  record State(
      long id,
      LocalDateTime issuedAt,
      String currentVersion,
      Long totalUnits,
      String description,
      Long monthlyCost) {}

  void insert(
      @Param("key") GeneratedId key,
      @Param("p") PlantRegistration plant,
      @Param("now") LocalDateTime now);

  State lock(@Param("id") long id);

  void update(@Param("id") long id, @Param("p") PlantPatch patch, @Param("now") LocalDateTime now);

  int delete(@Param("id") long id);
}
