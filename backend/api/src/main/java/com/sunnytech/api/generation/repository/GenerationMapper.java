package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface GenerationMapper {
  boolean plantExists(@Param("plantId") long plantId);

  boolean hasDirtyMonth(
      @Param("plantId") long plantId,
      @Param("firstMonth") LocalDate firstMonth,
      @Param("end") LocalDate end);

  List<GenerationRepository.Bucket> findRollups(
      @Param("plantId") long plantId,
      @Param("start") LocalDate start,
      @Param("end") LocalDate end,
      @Param("monthly") boolean monthly,
      @Param("wholeMonths") boolean wholeMonths);

  List<GenerationRepository.Bucket> findBuckets(
      @Param("plantId") long plantId,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end,
      @Param("granularity") GenerationGranularity granularity);
}
