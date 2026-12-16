package com.sunnytech.api.plant.controller;

import com.sunnytech.api.plant.dto.PlantDetailResponse;
import com.sunnytech.api.plant.service.PlantDetailService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PlantDetailController {
  private final PlantDetailService service;

  PlantDetailController(PlantDetailService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants/{plantId}")
  PlantDetailResponse detail(@PathVariable("plantId") long plantId) {
    return service.read(plantId);
  }
}
