package com.sunnytech.api.simulation.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.simulation.dto.SimulationRequest;
import com.sunnytech.api.simulation.dto.SimulationResponse;
import com.sunnytech.api.simulation.service.SimulationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class SimulationController {
  private final SimulationService service;

  SimulationController(SimulationService service) {
    this.service = service;
  }

  @PostMapping("/api/v1/plants/{plantId}/simulation")
  SimulationResponse simulate(
      @PathVariable("plantId") long plantId,
      @RequestBody JsonNode body,
      @AuthenticationPrincipal MemberLoginResult member) {
    return service.simulate(
        plantId, SimulationRequest.parse(body), member == null ? null : member.memberId());
  }
}
