package com.sunnytech.api.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

@ActiveProfiles({"test", "monitoring"})
@AutoConfigureObservability
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"management.server.port=0", "spring.datasource.url=jdbc:h2:mem:monitoring"})
class MonitoringMetricsIntegrationTest {
  @Autowired TestRestTemplate client;
  @LocalManagementPort int port;

  @Test
  @Sql(
      statements = {
        "CREATE TABLE generation_dirty(plant_id BIGINT)",
        "INSERT INTO generation_dirty VALUES (1), (2)"
      })
  void onlyPrometheusIsAvailableOnTheManagementListener() {
    var path = "/actuator/prometheus";
    var management = "http://127.0.0.1:" + port;
    assertThat(client.getForEntity(path, String.class).getStatusCode().is4xxClientError()).isTrue();
    var response = client.getForEntity(management + path, String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody())
        .contains(
            "generation_rollup_pending 2.0",
            "jvm_memory_used_bytes",
            "http_server_requests_seconds_bucket");
    for (var hidden : new String[] {"/actuator", "/actuator/env", "/actuator/health"}) {
      assertThat(
              client
                  .getForEntity(management + hidden, String.class)
                  .getStatusCode()
                  .is4xxClientError())
          .isTrue();
    }
  }
}
