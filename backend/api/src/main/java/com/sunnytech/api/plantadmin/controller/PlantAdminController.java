package com.sunnytech.api.plantadmin.controller;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plantadmin.dto.PlantAdminListResponse;
import com.sunnytech.api.plantadmin.dto.PlantAdminResponse.Created;
import com.sunnytech.api.plantadmin.dto.PlantAdminResponse.Updated;
import com.sunnytech.api.plantadmin.service.PlantAdminService;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/plants")
class PlantAdminController {
  private final PlantAdminService service;

  private final ObjectReader registrationReader;

  PlantAdminController(PlantAdminService service, ObjectMapper json) {
    // Parse DECIMAL inputs without a binary floating point round trip.
    registrationReader =
        json.readerFor(JsonNode.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    this.service = service;
  }

  @GetMapping
  PlantAdminListResponse list(
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) String issuance,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return service.list(keyword, issuance, page, size);
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  Created register(@RequestBody byte[] body) {
    try {
      return service.register(registrationReader.readValue(body));
    } catch (IOException e) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  @PatchMapping("/{plantId}")
  Updated update(@PathVariable long plantId, @RequestBody JsonNode body) {
    return service.update(plantId, body);
  }

  @DeleteMapping("/{plantId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(@PathVariable long plantId) {
    service.delete(plantId);
  }
}
