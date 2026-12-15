package com.sunnytech.api.tradingstatus.controller;

import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusRequest;
import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusResponse;
import com.sunnytech.api.tradingstatus.service.PlantTradingStatusService;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PlantTradingStatusController {
  private final PlantTradingStatusService service;

  PlantTradingStatusController(PlantTradingStatusService service) {
    this.service = service;
  }

  @PatchMapping("/api/v1/admin/plants/{plantId}/trading-status")
  PlantTradingStatusResponse change(
      @PathVariable long plantId, @RequestBody PlantTradingStatusRequest request) {
    return service.change(plantId, request);
  }
}
