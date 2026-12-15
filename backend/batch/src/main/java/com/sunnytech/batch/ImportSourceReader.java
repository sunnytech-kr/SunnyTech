package com.sunnytech.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

final class ImportSourceReader {
  private final Environment config;
  private final JdbcTemplate db;
  private final ObjectMapper json = new ObjectMapper();

  ImportSourceReader(Environment config, JdbcTemplate db) {
    this.config = config;
    this.db = db;
  }

  Map<ImportJob.Key, ImportJob.Value> read(ImportJob job) throws IOException, InterruptedException {
    var request = json.readTree(job.request());
    if (request.isTextual()) request = json.readTree(request.asText());
    var rows = new ImportJob.Rows(job);
    String source = job.source().name().toLowerCase(Locale.ROOT);
    String method = request.path("importMethod").asText();
    if ("FILE".equals(method)) {
      String fileId = request.path("fileId").asText();
      if (!fileId.matches("[a-zA-Z0-9_-]{1,64}")) throw new IllegalArgumentException();
      String configured = config.getProperty("imports.files." + source + "." + fileId);
      if (configured == null || configured.isBlank()) throw new IOException("File not configured");
      try (var reader = Files.newBufferedReader(Path.of(configured), StandardCharsets.UTF_8)) {
        parse(reader, job, rows);
      }
    } else if ("API".equals(method)) {
      if (!config.getProperty(
          "imports.api." + source + ".enabled",
          Boolean.class,
          job.source() == ImportJob.Source.SMP)) throw new IOException("API disabled");
      if (job.source() == ImportJob.Source.GENERATION) generation(job, rows);
      else if (!config.getProperty("imports.api." + source + ".url", "").isBlank())
        market(job, rows, source);
      else if (job.source() == ImportJob.Source.SMP) new KpxSmpClient().read(job, rows);
      else if (!new KpxRecClient()
          .read(
              job,
              rows,
              config.getProperty("KPX_SERVICE_KEY", config.getProperty("KOEN_SERVICE_KEY", ""))))
        return Map.of();
    } else throw new IllegalArgumentException();
    return rows.validated();
  }

  private void generation(ImportJob job, ImportJob.Rows rows)
      throws IOException, InterruptedException {
    String key = config.getProperty("KOEN_SERVICE_KEY", "");
    if (key.isBlank()) throw new IOException("Missing key");
    BigDecimal factor =
        switch (config.getProperty("koen.source-unit", "")) {
          case "kWh" -> BigDecimal.ONE;
          case "MWh" -> BigDecimal.valueOf(1000);
          default -> throw new IOException("Missing unit");
        };
    var client = new KoenSolarClient();
    var units =
        db.queryForList(
            "SELECT external_id FROM plant WHERE source_code='KOEN' ORDER BY id", String.class);
    if (units.isEmpty()) throw new IOException("No registered generators");
    for (var day = job.from(); day.isBefore(job.to()); day = day.plusDays(1)) {
      for (var id : units) {
        String[] pair = id.split(":", -1);
        if (pair.length != 2) throw new IllegalArgumentException();
        var values = client.read(key, day, pair[0], pair[1], factor);
        for (int h = 0; h < 24; h++) rows.add(id, day.atTime(h, 0), values.get(h), null);
      }
    }
  }

  // Trusted adapter provides a unit-normalized CSV page, never a caller-provided URL.
  private void market(ImportJob job, ImportJob.Rows rows, String source)
      throws IOException, InterruptedException {
    URI base = URI.create(config.getProperty("imports.api." + source + ".url", ""));
    if (!"https".equals(base.getScheme())
        || base.getHost() == null
        || base.getUserInfo() != null
        || base.getFragment() != null
        || base.getQuery() != null) throw new IOException("Invalid configured endpoint");
    var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    for (int page = 1; page <= 1000; page++) {
      if (page > 1) Thread.sleep(250);
      var uri =
          URI.create(
              base + "?from=" + job.from() + "&to=" + job.to() + "&page=" + page + "&size=1000");
      var builder =
          HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).header("Accept", "text/csv");
      String token = config.getProperty("imports.api." + source + ".token", "");
      if (!token.isBlank()) builder.header("Authorization", "Bearer " + token);
      var response =
          http.send(
              builder.GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() != 200) throw new IOException("Market source unavailable");
      try (var reader = new BufferedReader(new StringReader(response.body()))) {
        parse(reader, job, rows);
      }
      String more = response.headers().firstValue("X-Has-Next").orElseThrow(IOException::new);
      if (more.equals("false")) return;
      if (!more.equals("true")) throw new IOException("Invalid paging flag");
    }
    throw new IOException("Page limit exceeded");
  }

  private void parse(BufferedReader reader, ImportJob job, ImportJob.Rows rows) throws IOException {
    if (!job.source().header.equals(reader.readLine()))
      throw new IllegalArgumentException("Wrong source or unit");
    boolean rec = job.source() == ImportJob.Source.REC;
    for (String line; (line = reader.readLine()) != null; ) {
      String[] cells = line.split(",", -1);
      if (cells.length != (rec ? 4 : 3)) throw new IllegalArgumentException("Column count");
      LocalDateTime time =
          rec ? LocalDate.parse(cells[1]).atStartOfDay() : LocalDateTime.parse(cells[1]);
      rows.add(
          cells[0],
          time,
          cells[2].isEmpty() ? null : new BigDecimal(cells[2]),
          rec && !cells[3].isEmpty() ? Long.valueOf(cells[3]) : null);
    }
  }
}
