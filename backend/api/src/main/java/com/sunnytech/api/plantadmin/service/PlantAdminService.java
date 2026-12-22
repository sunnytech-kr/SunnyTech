package com.sunnytech.api.plantadmin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.plantadmin.dto.PlantAdminListResponse;
import com.sunnytech.api.plantadmin.dto.PlantAdminResponse.Created;
import com.sunnytech.api.plantadmin.dto.PlantAdminResponse.Updated;
import com.sunnytech.api.plantadmin.dto.PlantPatch;
import com.sunnytech.api.plantadmin.repository.PlantAdminMapper;
import com.sunnytech.api.plantadmin.repository.PlantAdminMapper.State;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PlantAdminService {
  private final PlantAdminMapper mapper;
  private final Clock clock;
  private final PlantPhotoService photos;

  PlantAdminService(PlantAdminMapper mapper, Clock clock, PlantPhotoService photos) {
    this.mapper = mapper;
    this.clock = clock;
    this.photos = photos;
  }

  @Transactional(readOnly = true)
  public PlantAdminListResponse list(String keyword, String issuance, int page, int size) {
    if (page < 0
        || size < 1
        || size > 100
        || (keyword != null && keyword.length() > 255)
        || (issuance != null && !"ISSUED".equals(issuance) && !"DRAFT".equals(issuance))) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    long offset = (long) page * size;
    var filter =
        new PlantAdminMapper.Filter(
            keyword == null || keyword.isBlank() ? null : keyword.strip(), issuance, offset, size);
    var counts = mapper.count(filter);
    long total = counts.total();
    return new PlantAdminListResponse(
        mapper.search(filter),
        page,
        size,
        total,
        (total + size - 1) / size,
        offset + size < total,
        counts.issued(),
        total - counts.issued());
  }

  public Created register(JsonNode body) {
    var plant = PlantInput.registration(body);
    var key = new GeneratedId();
    var now = nowUtc();
    try {
      mapper.insert(key, plant, now);
    } catch (DuplicateKeyException e) {
      throw new BusinessException(ErrorCode.DUPLICATE_PLANT);
    }
    return new Created(key.getId(), "DRAFT", KoreanTime.fromUtc(now));
  }

  public Updated update(long id, JsonNode body) {
    var state = lock(id);
    var patch = PlantInput.patch(body, issued(state), state);
    // Valuation publication compares updatedAt under this same lock, even for equal clock ticks.
    var now = nowUtc();
    if (!now.isAfter(state.updatedAt())) now = state.updatedAt().plus(1, ChronoUnit.MICROS);
    if (termsChanged(patch, state)) mapper.supersedeValuations(id);
    mapper.update(id, patch, now);
    return new Updated(
        id,
        patch.hasDescription() ? patch.description() : state.description(),
        patch.monthlyOperatingCostKrw() != null
            ? patch.monthlyOperatingCostKrw()
            : state.monthlyCost(),
        KoreanTime.fromUtc(now));
  }

  private static boolean termsChanged(PlantPatch p, State s) {
    return changed(p.capacityKw(), s.capacityKw())
        || changed(p.recWeight(), s.recWeight())
        || changed(p.monthlyOperatingCostKrw(), s.monthlyCost())
        || changed(p.discountRatePct(), s.discountRatePct())
        || changed(p.operationStartDate(), s.operationStartDate())
        || changed(p.operationEndDate(), s.operationEndDate())
        || changed(p.targetInitialPriceKrw(), s.targetInitialPriceKrw());
  }

  private static <T extends Comparable<? super T>> boolean changed(T next, T previous) {
    return next != null && (previous == null || next.compareTo(previous) != 0);
  }

  public void delete(long id) {
    if (issued(lock(id))) throw new BusinessException(ErrorCode.ALREADY_ISSUED);
    photos.removeAfterCommit(id);
    try {
      if (mapper.delete(id) != 1) throw new BusinessException(ErrorCode.ALREADY_ISSUED);
    } catch (DataIntegrityViolationException e) {
      // The foreign keys protect existing references as well as concurrent inserts.
      throw new BusinessException(ErrorCode.PLANT_HAS_DEPENDENCIES);
    }
  }

  private State lock(long id) {
    if (id <= 0) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    var plant = mapper.lock(id);
    if (plant == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    return plant;
  }

  private boolean issued(State plant) {
    return plant.issuedAt() != null || plant.currentVersion() != null || plant.totalUnits() != null;
  }

  private LocalDateTime nowUtc() {
    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
  }
}
