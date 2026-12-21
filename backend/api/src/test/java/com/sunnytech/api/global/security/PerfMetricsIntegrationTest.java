package com.sunnytech.api.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles({"test", "perf"})
@AutoConfigureObservability
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"management.server.port=0", "spring.datasource.url=jdbc:h2:mem:perf"})
class PerfMetricsIntegrationTest {
  @Autowired TestRestTemplate client;
  @LocalManagementPort int port;

  @Test
  void metricsAreAvailableOnlyOnManagementPort() {
    var path = "/actuator/prometheus";
    assertThat(client.getForEntity(path, String.class).getStatusCode().is4xxClientError()).isTrue();
    var response = client.getForEntity("http://localhost:" + port + path, String.class);
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody())
        .contains("jvm_memory_used_bytes", "http_server_requests_seconds_bucket");
  }
}
