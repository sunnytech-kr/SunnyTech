package com.sunnytech.api.aisearch.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.aisearch.dto.AiSearchResponse;
import com.sunnytech.api.aisearch.dto.AiSearchResponse.Conditions;
import com.sunnytech.api.forecast.AiClient;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plant.service.PlantListService;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class AiSearchService {
  private static final Set<String> REGIONS =
      Set.of(
          "SEOUL",
          "BUSAN",
          "DAEGU",
          "INCHEON",
          "GWANGJU",
          "DAEJEON",
          "ULSAN",
          "SEJONG",
          "GYEONGGI",
          "GANGWON",
          "CHUNGBUK",
          "CHUNGNAM",
          "JEONBUK",
          "JEONNAM",
          "GYEONGBUK",
          "GYEONGNAM",
          "JEJU");
  private final AiClient ai;
  private final PlantListService plants;

  AiSearchService(AiClient ai, PlantListService plants) {
    this.ai = ai;
    this.plants = plants;
  }

  public AiSearchResponse search(String query, int page, int size) {
    if (query == null
        || query.isBlank()
        || query.length() > 255
        || page < 0
        || size < 1
        || size > 100) throw new BusinessException(ErrorCode.INVALID_SEARCH_QUERY);
    String keyword = query.strip();
    JsonNode result;
    try {
      result = ai.post("/internal/v1/search-conditions", Map.of("query", keyword));
    } catch (IllegalArgumentException unsupported) {
      throw new BusinessException(ErrorCode.UNSUPPORTED_SEARCH_CONDITION);
    } catch (IllegalStateException unavailable) {
      // Ordinary name search uses the same bound keyword and paging as GET /plants.
      return AiSearchResponse.from(
          new Conditions(null, null, null),
          "NAME",
          "ASC",
          plants.list(keyword, null, null, null, "NAME", "ASC", page, size));
    }
    if (result == null || !result.isObject() || !result.path("conditions").isObject())
      throw new BusinessException(ErrorCode.AI_SEARCH_UNAVAILABLE);
    JsonNode filters = result.get("conditions");
    if (result.size() != 3 || filters.size() != 3)
      throw new BusinessException(ErrorCode.UNSUPPORTED_SEARCH_CONDITION);
    String region = allowed(filters.path("region"), REGIONS, true);
    String risk = allowed(filters.path("riskLevel"), Set.of("LOW", "MEDIUM", "HIGH"), true);
    String sort = allowed(result.path("sortBy"), Set.of("PRICE", "NAME", "DIVIDEND_YIELD"), false);
    String direction = allowed(result.path("sortDirection"), Set.of("ASC", "DESC"), false);
    JsonNode yieldPct = filters.path("minDividendYieldPct");
    if (!yieldPct.isNull()
        && (!yieldPct.isNumber()
            || !Double.isFinite(yieldPct.doubleValue())
            || yieldPct.decimalValue().signum() < 0))
      throw new BusinessException(ErrorCode.UNSUPPORTED_SEARCH_CONDITION);
    var conditions =
        new Conditions(region, yieldPct.isNull() ? null : yieldPct.decimalValue(), risk);
    return AiSearchResponse.from(
        conditions,
        sort,
        direction,
        plants.list(
            null, region, conditions.minDividendYieldPct(), risk, sort, direction, page, size));
  }

  private static String allowed(JsonNode value, Set<String> options, boolean nullable) {
    if (nullable && value.isNull()) return null;
    if (!value.isTextual() || !options.contains(value.textValue()))
      throw new BusinessException(ErrorCode.UNSUPPORTED_SEARCH_CONDITION);
    return value.textValue();
  }
}
