package com.sunnytech.api.global.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class AccessLogFilterTest {
  private static final String UUID = "a03ddab0-f63a-4615-9ba0-e75ffac93cf7";

  @org.springframework.boot.test.context.TestComponent
  @RestController
  static class Endpoint {
    @GetMapping("/api/v1/plants/{plantId}")
    String getPlant() {
      throw new IllegalArgumentException("secret details");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    org.springframework.http.ResponseEntity<String> handle() {
      return org.springframework.http.ResponseEntity.badRequest().body("secret response");
    }
  }

  @Test
  void recordsMvcPatternAndResolvedException(@TempDir Path directory) throws Exception {
    var file = directory.resolve("access.json");
    var filter = new AccessLogFilter(file.toString(), true);
    try {
      var mvc = MockMvcBuilders.standaloneSetup(new Endpoint()).addFilters(filter).build();
      var response =
          mvc.perform(get("/api/v1/plants/secret?token=secret").header("X-Sunny-Trace", UUID))
              .andReturn()
              .getResponse();
      assertThat(response.getStatus()).isEqualTo(400);
      assertThat(response.getHeader("X-Trace-Id")).isEqualTo(UUID.replace("-", ""));
    } finally {
      filter.destroy();
    }
    var raw = Files.readString(file);
    assertThat(raw).doesNotContain("secret");
    var event = new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw);
    assertThat(event.get("route").asText()).isEqualTo("/api/v1/plants/{plantId}");
    assertThat(event.get("exception").asText()).isEqualTo("IllegalArgumentException");
    assertThat(event.get("event_id").asText()).matches("[a-f0-9]{32}");
    assertThat(event.get("trace_id").asText()).isEqualTo(UUID.replace("-", ""));
    assertThat(event.get("status").asInt()).isEqualTo(400);
    assertThat(event.get("source").asText()).isEqualTo("spring");
  }

  @Test
  void rejectsAmbiguousAndMalformedEdgeIds(@TempDir Path directory) throws Exception {
    var file = directory.resolve("access.json");
    var filter = new AccessLogFilter(file.toString(), true);
    try {
      for (String value :
          new String[] {
            UUID, UUID.toUpperCase(java.util.Locale.ROOT), UUID.replace("-4", "-1"), "secret"
          }) {
        var request = new MockHttpServletRequest("GET", "/secret");
        request.addHeader("X-Sunny-Trace", value);
        if (value.equals(UUID)) request.addHeader("X-Sunny-Trace", UUID);
        request.setAttribute(
            org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
            "/api/v1/secret?token=secret");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {});
        assertThat(response.getHeader("X-Trace-Id"))
            .matches("[a-f0-9]{32}")
            .isNotEqualTo(value.replace("-", ""));
      }
    } finally {
      filter.destroy();
    }
    assertThat(Files.readString(file)).doesNotContain("secret").contains("UNMATCHED");
  }

  @Test
  void disabledByDefault() {
    new ApplicationContextRunner()
        .withUserConfiguration(AccessLogFilter.class)
        .run(context -> assertThat(context).doesNotHaveBean(AccessLogFilter.class));
  }

  @Test
  void writesOnlyAllowedMetadataAndRestoresContext(@TempDir Path directory) throws Exception {
    Path file = directory.resolve("access.json");
    AccessLogFilter filter = new AccessLogFilter(file.toString(), false);
    var request = new MockHttpServletRequest("POST", "/secret");
    request.addHeader("X-Sunny-Trace", UUID);
    request.addHeader("Authorization", "Bearer secret");
    request.addHeader("X-Trace-Id", "secret");
    request.setQueryString("token=secret");
    request.setContent("secret".getBytes());
    var response = new MockHttpServletResponse();
    try (var ignored = MDC.putCloseable("trace_id", "secret")) {
      filter.doFilter(
          request,
          response,
          (req, res) -> {
            assertThat(MDC.get("trace_id")).isEqualTo(response.getHeader("X-Trace-Id"));
            response.setStatus(401);
          });
      assertThat(MDC.get("trace_id")).isEqualTo("secret");
      var invalid = new MockHttpServletRequest("secret", "/");
      assertThatThrownBy(
              () ->
                  filter.doFilter(
                      invalid,
                      new MockHttpServletResponse(),
                      (req, res) -> {
                        throw new IOException("secret");
                      }))
          .isInstanceOf(IOException.class);
    } finally {
      filter.destroy();
    }
    String trace = response.getHeader("X-Trace-Id");
    assertThat(trace).matches("[a-f0-9]{32}");
    var lines = Files.readAllLines(file);
    assertThat(lines).hasSize(2);
    assertThat(trace).isNotEqualTo(UUID.replace("-", ""));
    assertThat(lines.get(0))
        .doesNotContain("secret")
        .contains(trace, "UNMATCHED", "NONE", "\"status\":401");
    assertThat(lines.get(1))
        .doesNotContain("secret")
        .contains("\"method\":\"OTHER\",\"status\":500", "IOException");
  }

  @Test
  void linksMultipleOperationsWithoutLeakingInputs(@TempDir Path directory) throws Exception {
    var file = directory.resolve("access.json");
    var filter = new AccessLogFilter(file.toString(), false);
    var response = new MockHttpServletResponse();
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var client =
        new com.sunnytech.api.forecast.AiClient(
            new org.springframework.mock.env.MockEnvironment(), mapper);
    try {
      filter.doFilter(
          new MockHttpServletRequest("POST", "/secret"),
          response,
          (req, res) -> {
            assertThatThrownBy(() -> client.post("/internal/v1/risk-analysis", "secret"))
                .isInstanceOf(IllegalStateException.class);
            var timer = new OperationLog.Timing();
            assertThatThrownBy(
                    () ->
                        timer.lockQuery(
                            () -> {
                              throw new IllegalStateException("secret");
                            }))
                .isInstanceOf(IllegalStateException.class);
            timer.finish(OperationLog.Operation.BUY, OperationLog.Outcome.FAILED);
          });
      new OperationLog.Timing().finish(OperationLog.Operation.BUY, OperationLog.Outcome.REPLAYED);
    } finally {
      filter.destroy();
    }
    var lines = Files.readAllLines(file);
    assertThat(lines).hasSize(3);
    for (var line : lines)
      assertThat(line).contains(response.getHeader("X-Trace-Id")).doesNotContain("secret");
    assertThat(lines.get(0)).contains("RISK", "FAILED").doesNotContain("lock_query_ms");
    assertThat(lines.get(1)).contains("BUY", "FAILED", "lock_query_ms");
    assertThat(mapper.readTree(lines.get(0)).get("event_id").asText())
        .isNotEqualTo(mapper.readTree(lines.get(1)).get("event_id").asText());
  }
}
