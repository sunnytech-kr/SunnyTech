package com.sunnytech.api.settlementstatus.controller;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.settlementstatus.dto.SettlementRunStatusResponse;
import com.sunnytech.api.settlementstatus.service.SettlementRunStatusService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SettlementRunStatusController {
  private final SettlementRunStatusService status;

  SettlementRunStatusController(SettlementRunStatusService status) {
    this.status = status;
  }

  @GetMapping("/api/v1/admin/settlement-runs/{runId}")
  ResponseEntity<SettlementRunStatusResponse> read(@PathVariable String runId) {
    long id;
    try {
      id = Long.parseLong(runId);
    } catch (NumberFormatException invalidId) {
      throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
    }
    if (id <= 0) {
      throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status.read(id));
  }
}
