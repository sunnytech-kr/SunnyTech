package com.sunnytech.api.plantadmin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plant.service.PlantRegion;
import com.sunnytech.api.plantadmin.dto.PlantPatch;
import com.sunnytech.api.plantadmin.dto.PlantRegistration;
import com.sunnytech.api.plantadmin.repository.PlantAdminMapper.State;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

final class PlantInput {
  private static final Set<String> REGISTRATION =
      Set.of(
          "name",
          "description",
          "region",
          "capacityKw",
          "sourceCode",
          "externalId",
          "marketRegion",
          "operationStartDate",
          "operationEndDate",
          "targetInitialPriceKrw",
          "discountRatePct",
          "recWeight",
          "monthlyOperatingCostKrw");
  private static final Set<String> DISPLAY = Set.of("name", "description", "region");
  private static final Set<String> EDITABLE =
      Set.of(
          "capacityKw",
          "recWeight",
          "monthlyOperatingCostKrw",
          "discountRatePct",
          "operationStartDate",
          "operationEndDate",
          "targetInitialPriceKrw");
  private static final Set<String> TERMS =
      Set.of(
          "monthlyOperatingCostKrw",
          "capacityKw",
          "sourceCode",
          "externalId",
          "marketRegion",
          "operationStartDate",
          "operationEndDate",
          "targetInitialPriceKrw",
          "discountRatePct",
          "recWeight",
          "totalIssuedUnits",
          "totalUnits");

  private PlantInput() {}

  static PlantRegistration registration(JsonNode body) {
    requireObject(body);
    body.fieldNames()
        .forEachRemaining(
            k -> {
              if (!REGISTRATION.contains(k)) throw invalid();
            });
    var start = date(body.get("operationStartDate"));
    var end = date(body.get("operationEndDate"));
    String source = text(body.get("sourceCode"), 32);
    String external = text(body.get("externalId"), 128);
    String market = text(body.get("marketRegion"), 32);
    if (!end.isAfter(start) || !Set.of("MAINLAND", "JEJU").contains(market)) throw invalid();
    if ("KOEN".equalsIgnoreCase(source) && !external.matches("[^:\\s]+:[^:\\s]+")) throw invalid();
    var capacity = decimal(body.get("capacityKw"), 14);
    long target =
        body.has("targetInitialPriceKrw") ? whole(body.get("targetInitialPriceKrw")) : 10000;
    if (capacity.signum() == 0 || target == 0) throw invalid();
    return new PlantRegistration(
        text(body.get("name"), 255),
        description(body),
        PlantRegion.code(text(body.get("region"), 80)),
        capacity,
        source,
        external,
        market,
        start,
        end,
        target,
        body.has("discountRatePct")
            ? decimal(body.get("discountRatePct"), 6)
            : BigDecimal.valueOf(8),
        decimal(body.get("recWeight"), 6),
        whole(body.get("monthlyOperatingCostKrw")));
  }

  static PlantPatch patch(JsonNode body, boolean issued, State state) {
    requireObject(body);
    if (issued && TERMS.stream().anyMatch(body::has))
      throw new BusinessException(ErrorCode.ALREADY_ISSUED);
    body.fieldNames()
        .forEachRemaining(
            k -> {
              if (!DISPLAY.contains(k) && !EDITABLE.contains(k)) throw invalid();
            });
    var start = body.has("operationStartDate") ? date(body.get("operationStartDate")) : null;
    var end = body.has("operationEndDate") ? date(body.get("operationEndDate")) : null;
    var mergedStart = start == null ? state.operationStartDate() : start;
    var mergedEnd = end == null ? state.operationEndDate() : end;
    if ((start != null || end != null)
        && mergedStart != null
        && mergedEnd != null
        && !mergedEnd.isAfter(mergedStart)) throw invalid();
    var capacity = body.has("capacityKw") ? decimal(body.get("capacityKw"), 14) : null;
    Long target =
        body.has("targetInitialPriceKrw") ? whole(body.get("targetInitialPriceKrw")) : null;
    if ((capacity != null && capacity.signum() == 0) || (target != null && target == 0))
      throw invalid();
    return new PlantPatch(
        body.has("name") ? text(body.get("name"), 255) : null,
        body.has("description"),
        description(body),
        body.has("region") ? PlantRegion.code(text(body.get("region"), 80)) : null,
        capacity,
        body.has("recWeight") ? decimal(body.get("recWeight"), 6) : null,
        body.has("monthlyOperatingCostKrw") ? whole(body.get("monthlyOperatingCostKrw")) : null,
        body.has("discountRatePct") ? decimal(body.get("discountRatePct"), 6) : null,
        start,
        end,
        target);
  }

  private static void requireObject(JsonNode body) {
    if (body == null || !body.isObject() || body.isEmpty()) throw invalid();
  }

  private static String text(JsonNode node, int limit) {
    if (node == null || !node.isTextual()) throw invalid();
    String s = node.textValue().strip();
    if (s.isBlank() || s.codePointCount(0, s.length()) > limit) throw invalid();
    return s;
  }

  private static String description(JsonNode body) {
    if (!body.hasNonNull("description")) return null;
    var node = body.get("description");
    if (!node.isTextual() || node.textValue().getBytes(StandardCharsets.UTF_8).length > 65535)
      throw invalid();
    return node.textValue();
  }

  private static LocalDate date(JsonNode node) {
    try {
      LocalDate d = LocalDate.parse(text(node, 10));
      if (d.getYear() < 1000 || d.getYear() > 9999) throw invalid();
      return d;
    } catch (DateTimeParseException e) {
      throw invalid();
    }
  }

  private static long whole(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.longValue() < 0) throw invalid();
    return node.longValue();
  }

  private static BigDecimal decimal(JsonNode node, int integerDigits) {
    if (node == null || !node.isNumber() || !Double.isFinite(node.doubleValue())) throw invalid();
    BigDecimal value = node.decimalValue().stripTrailingZeros();
    if (value.signum() < 0
        || value.scale() > 6
        || value.precision() - value.scale() > integerDigits) throw invalid();
    return value;
  }

  private static BusinessException invalid() {
    return new BusinessException(ErrorCode.INVALID_REQUEST);
  }
}
