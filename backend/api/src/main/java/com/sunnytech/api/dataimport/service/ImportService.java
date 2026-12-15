package com.sunnytech.api.dataimport.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.dataimport.dto.ImportRequest;
import com.sunnytech.api.dataimport.dto.ImportResponse.Accepted;
import com.sunnytech.api.dataimport.dto.ImportResponse.Result;
import com.sunnytech.api.dataimport.repository.ImportMapper;
import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class ImportService {
  private final ImportMapper mapper;
  private final Environment env;
  private final ObjectMapper json;
  private final Clock clock;

  ImportService(ImportMapper mapper, Environment env, ObjectMapper json, Clock clock) {
    this.mapper = mapper;
    this.env = env;
    this.json = json;
    this.clock = clock;
  }

  public Accepted request(long actor, ImportRequest r) {
    QueryPeriodValidator.validateDates(r.from(), r.to());
    if (r.to().isAfter(r.from().plusYears(5))
        || r.to().isAfter(LocalDate.now(clock.withZone(KoreanTime.ZONE))))
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    String source = r.dataSource().toLowerCase(Locale.ROOT);
    if (r.fileId() != null) {
      if (env.getProperty("imports.files." + source + "." + r.fileId(), "").isBlank())
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    } else if (!env.getProperty(
        "imports.api." + source + ".enabled", Boolean.class, "smp".equals(source))) {
      throw new BusinessException(ErrorCode.DATA_UNAVAILABLE);
    }
    String range = "DATA_IMPORT:" + r.dataSource() + ":" + r.from() + ":" + r.to();
    var key = new GeneratedId();
    var now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    // A single autocommitted INSERT arbitrates concurrent requests via the unique active key.
    try {
      mapper.enqueue(key, actor, r, range, json.writeValueAsString(r), now);
      return new Accepted(key.getId(), r.dataSource(), "QUEUED", KoreanTime.fromUtc(now));
    } catch (DuplicateKeyException e) {
      var existing = mapper.active(range);
      if (existing == null) throw new BusinessException(ErrorCode.DATA_UNAVAILABLE);
      return new Accepted(
          existing.id(),
          existing.source(),
          existing.status(),
          KoreanTime.fromUtc(existing.requested()));
    } catch (JsonProcessingException e) {
      throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
    }
  }

  public Result read(long id) {
    if (id <= 0) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    var run = mapper.find(id);
    if (run == null) throw new BusinessException(ErrorCode.IMPORT_NOT_FOUND);
    try {
      JsonNode counts =
          run.result() == null ? json.createObjectNode() : json.readTree(run.result());
      if (counts.isTextual()) counts = json.readTree(counts.asText());
      return new Result(
          id,
          run.source(),
          run.status(),
          counts.path("totalRecords").asLong(),
          counts.path("insertedRecords").asLong(),
          counts.path("updatedRecords").asLong(),
          counts.path("skippedRecords").asLong(),
          counts.path("failedRecords").asLong(),
          KoreanTime.fromUtc(run.started()),
          KoreanTime.fromUtc(run.completed()),
          run.failure());
    } catch (JsonProcessingException e) {
      throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
    }
  }
}
