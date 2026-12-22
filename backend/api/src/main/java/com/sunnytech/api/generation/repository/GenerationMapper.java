package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface GenerationMapper {
  boolean plantExists(@Param("plantId") long plantId);

  List<LocalDate> findDirtyMonths(
      @Param("plantId") long plantId,
      @Param("firstMonth") LocalDate firstMonth,
      @Param("end") LocalDate end);

  List<GenerationRepository.Bucket> findRollups(
      @Param("plantId") long plantId,
      @Param("ranges") List<GenerationRepository.Range> ranges,
      @Param("monthly") boolean monthly,
      @Param("wholeMonths") boolean wholeMonths);

  List<GenerationRepository.Bucket> findBuckets(
      @Param("plantId") long plantId,
      @Param("ranges") List<GenerationRepository.Range> ranges,
      @Param("granularity") GenerationGranularity granularity);
}
