package com.sunnytech.api.generation.controller;

import com.sunnytech.api.generation.GenerationGranularity;
import com.sunnytech.api.generation.dto.GenerationResponse;
import com.sunnytech.api.generation.service.GenerationService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class GenerationController {
  private final GenerationService service;

  GenerationController(GenerationService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants/{plantId}/generation")
  GenerationResponse generation(
      @PathVariable("plantId") long plantId,
      @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(name = "granularity", defaultValue = "TOTAL")
          GenerationGranularity granularity) {
    return service.read(plantId, from, to, granularity);
  }
}
