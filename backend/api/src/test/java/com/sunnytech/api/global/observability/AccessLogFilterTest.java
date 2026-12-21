package com.sunnytech.api.global.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AccessLogFilterTest {
  @Test
  void disabledByDefault() {
    new ApplicationContextRunner()
        .withUserConfiguration(AccessLogFilter.class)
        .run(context -> assertThat(context).doesNotHaveBean(AccessLogFilter.class));
  }

  @Test
  void writesOnlyAllowedMetadataAndRestoresContext(@TempDir Path directory) throws Exception {
    Path file = directory.resolve("access.json");
    AccessLogFilter filter = new AccessLogFilter(file.toString());
    var request = new MockHttpServletRequest("POST", "/secret");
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
    assertThat(lines.get(0))
        .matches(
            "\\{\"trace_id\":\""
                + trace
                + "\",\"method\":\"POST\",\"status\":401,\"duration_ms\":[0-9]+\\}");
    assertThat(lines.get(1))
        .doesNotContain("secret")
        .contains("\"method\":\"OTHER\",\"status\":500");
  }

  @Test
  void linksMultipleOperationsWithoutLeakingInputs(@TempDir Path directory) throws Exception {
    var file = directory.resolve("access.json");
    var filter = new AccessLogFilter(file.toString());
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
