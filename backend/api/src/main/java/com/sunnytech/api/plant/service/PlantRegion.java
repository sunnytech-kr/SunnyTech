package com.sunnytech.api.plant.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Display regions only. Electricity pricing uses market_region separately. */
public final class PlantRegion {
  private PlantRegion() {}

  private static final Map<String, List<String>> ALIASES =
      Map.ofEntries(
          Map.entry("SEOUL", List.of("서울", "서울특별시")),
          Map.entry("BUSAN", List.of("부산", "부산광역시")),
          Map.entry("DAEGU", List.of("대구", "대구광역시")),
          Map.entry("INCHEON", List.of("인천", "인천광역시")),
          Map.entry("GWANGJU", List.of("광주", "광주광역시")),
          Map.entry("DAEJEON", List.of("대전", "대전광역시")),
          Map.entry("ULSAN", List.of("울산", "울산광역시")),
          Map.entry("SEJONG", List.of("세종", "세종특별자치시")),
          Map.entry("GYEONGGI", List.of("경기", "경기도")),
          Map.entry("GANGWON", List.of("강원", "강원도", "강원특별자치도")),
          Map.entry("CHUNGBUK", List.of("충북", "충청북도")),
          Map.entry("CHUNGNAM", List.of("충남", "충청남도")),
          Map.entry("JEONBUK", List.of("전북", "전라북도", "전북특별자치도")),
          Map.entry("JEONNAM", List.of("전남", "전라남도")),
          Map.entry("GYEONGBUK", List.of("경북", "경상북도")),
          Map.entry("GYEONGNAM", List.of("경남", "경상남도")),
          Map.entry("JEJU", List.of("제주", "제주도", "제주특별자치도")));

  public static java.util.Set<String> codes() {
    return ALIASES.keySet();
  }

  public static String code(String value) {
    if (value == null) return null;
    String key = value.strip().toUpperCase(Locale.ROOT);
    if (ALIASES.containsKey(key)) return key;
    for (var entry : ALIASES.entrySet()) {
      if (entry.getValue().contains(key)) return entry.getKey();
    }
    return value;
  }

  static List<String> matches(String value) {
    if (value == null) return null;
    String code = code(value);
    if (!ALIASES.containsKey(code)) return List.of(value);
    var names = new java.util.ArrayList<>(ALIASES.get(code));
    names.add(code);
    return names;
  }
}
