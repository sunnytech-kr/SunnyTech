package com.sunnytech.api.issuance.controller;

import com.sunnytech.api.issuance.dto.PlantIssuanceResponse;
import com.sunnytech.api.issuance.service.PlantIssuanceService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PlantIssuanceController {
  private final PlantIssuanceService issuance;

  PlantIssuanceController(PlantIssuanceService issuance) {
    this.issuance = issuance;
  }

  @PostMapping("/api/v1/admin/plants/{plantId}/issuance")
  @ResponseStatus(HttpStatus.CREATED)
  PlantIssuanceResponse issue(@PathVariable long plantId) {
    return issuance.issue(plantId);
  }
}
