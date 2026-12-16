package com.sunnytech.api.dataimport.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.Set;

public record ImportRequest(
    String dataSource, LocalDate from, LocalDate to, String importMethod, String fileId) {
  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static ImportRequest parse(JsonNode node) {
    if (!node.isObject()) throw new IllegalArgumentException();
    var fields = Set.of("dataSource", "from", "to", "importMethod", "fileId");
    node.properties()
        .iterator()
        .forEachRemaining(
            e -> {
              if (!fields.contains(e.getKey()) || !e.getValue().isTextual())
                throw new IllegalArgumentException();
            });
    String source = node.path("dataSource").asText("");
    String method = node.path("importMethod").asText("");
    String file = node.path("fileId").textValue();
    if (!Set.of("GENERATION", "SMP", "REC").contains(source)
        || !Set.of("API", "FILE").contains(method)
        || ("FILE".equals(method)
            ? file == null || !file.matches("[a-zA-Z0-9_-]{1,64}")
            : file != null)) throw new IllegalArgumentException();
    return new ImportRequest(
        source,
        LocalDate.parse(node.path("from").asText("")),
        LocalDate.parse(node.path("to").asText("")),
        method,
        file);
  }
}
