package com.sunnytech.api.global.history;

import java.util.List;

public record PageResponse<T>(
    List<T> items, int page, int size, long totalElements, long totalPages, boolean hasNext) {}
