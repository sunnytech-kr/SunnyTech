package com.sunnytech.api.valuation.controller;

import com.sunnytech.api.valuation.dto.ValuationResponse;
import com.sunnytech.api.valuation.service.ValuationService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ValuationController {
  private final ValuationService service;

  ValuationController(ValuationService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/admin/plants/{plantId}/valuations")
  ValuationResponse value(@PathVariable long plantId) {
    return service.value(plantId);
  }
}
