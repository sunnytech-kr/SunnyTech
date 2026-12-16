package com.sunnytech.api.plant.repository;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface PlantDetailMapper {
  Optional<PlantDetailRepository.Detail> find(@Param("plantId") long plantId);
}
