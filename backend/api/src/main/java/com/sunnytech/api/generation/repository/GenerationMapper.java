package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface GenerationMapper {
  boolean plantExists(@Param("plantId") long plantId);

  List<GenerationRepository.Bucket> findBuckets(
      @Param("plantId") long plantId,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end,
      @Param("granularity") GenerationGranularity granularity);
}
