package com.sunnytech.api.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AiClientTest {
  @Test
  void sendsSearchWithoutCleartextHttp2Upgrade() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String path = "/internal/v1/search-conditions";
    server.createContext(
        path,
        exchange -> {
          try (exchange) {
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestHeaders().containsKey("Upgrade")) {
              exchange.sendResponseHeaders(400, -1);
              return;
            }
            byte[] body = "{\"region\":\"SEOUL\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try {
      var env =
          new MockEnvironment()
              .withProperty("AI_SERVICE_URL", "http://127.0.0.1:" + server.getAddress().getPort())
              .withProperty("AI_SERVICE_TOKEN", "test");
      var client = new AiClient(env, new ObjectMapper());
      var result = client.post(path, Map.of("query", "서울"));
      assertThat(result.path("region").asText()).isEqualTo("SEOUL");
    } finally {
      server.stop(0);
    }
  }
}
