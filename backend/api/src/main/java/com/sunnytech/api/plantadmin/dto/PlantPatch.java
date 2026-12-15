package com.sunnytech.api.plantadmin.dto;

public record PlantPatch(
    String name,
    boolean hasDescription,
    String description,
    String region,
    Long monthlyOperatingCostKrw) {}
