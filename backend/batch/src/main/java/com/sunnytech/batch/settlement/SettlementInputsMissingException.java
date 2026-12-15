package com.sunnytech.batch.settlement;

import java.util.List;

final class SettlementInputsMissingException extends RuntimeException {
  private final List<String> sources;

  SettlementInputsMissingException(List<String> sources) {
    super("Missing settlement inputs: " + String.join(", ", sources));
    this.sources = List.copyOf(sources);
  }

  List<String> sources() {
    return sources;
  }
}
