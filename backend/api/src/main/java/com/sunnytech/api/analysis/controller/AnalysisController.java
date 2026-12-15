package com.sunnytech.api.analysis.controller;

import com.sunnytech.api.analysis.dto.AnalysisResponse;
import com.sunnytech.api.analysis.service.AnalysisService;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import org.springframework.web.bind.annotation.*;

@RestController
class AnalysisController {
  private final AnalysisService service;

  AnalysisController(AnalysisService service) {
    this.service = service;
  }

  @GetMapping("/api/v1/plants/{plantId}/analysis")
  AnalysisResponse analyze(
      @PathVariable("plantId") long plantId,
      @RequestParam(value = "horizonMonths", required = false) String horizon,
      @RequestParam(value = "units", required = false) String units) {
    return service.analyze(
        plantId,
        horizon == null ? 12 : positive(horizon, ErrorCode.INVALID_HORIZON),
        units == null ? 1 : positive(units, ErrorCode.INVALID_QUANTITY));
  }

  private long positive(String raw, ErrorCode error) {
    try {
      long value = Long.parseLong(raw);
      if (value > 0 && raw.matches("[0-9]+")) return value;
    } catch (NumberFormatException ignored) {
      // Invalid syntax and overflow use the field-specific contract error.
    }
    throw new BusinessException(error);
  }
}
