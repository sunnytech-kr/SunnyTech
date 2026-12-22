package com.sunnytech.api.forecast;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.global.observability.OperationLog.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class AiClient {
  // Uvicorn does not support the cleartext HTTP/2 upgrade (h2c).
  private final HttpClient http =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(2))
          .build();
  private final ObjectMapper mapper;
  private final String base;
  private final String token;

  public AiClient(Environment env, ObjectMapper mapper) {
    this.mapper = mapper;
    base = env.getProperty("AI_SERVICE_URL", "http://127.0.0.1:8000").replaceAll("/+$", "");
    token = env.getProperty("AI_SERVICE_TOKEN", "").strip();
  }

  public JsonNode post(String path, Object body) {
    Operation operation =
        switch (path) {
          case "/internal/v1/forecasts" -> Operation.FORECAST;
          case "/internal/v1/plant-analysis" -> Operation.ANALYSIS;
          case "/internal/v1/risk-analysis" -> Operation.RISK;
          case "/internal/v1/search-conditions" -> Operation.SEARCH;
          default -> null;
        };
    Timing timing = new Timing();
    Outcome outcome = Outcome.FAILED;
    try {
      if (token.isEmpty() || !path.matches("/internal/v1/[a-z-]+"))
        throw new IllegalStateException("AI service unavailable");
      var request =
          HttpRequest.newBuilder(URI.create(base + path))
              .timeout(Duration.ofSeconds(10))
              .header("Content-Type", "application/json")
              .header("Authorization", "Bearer " + token)
              .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
              .build();
      var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      outcome = Outcome.HTTP_ERROR;
      if (response.statusCode() == 422 && path.equals("/internal/v1/search-conditions"))
        throw new IllegalArgumentException("Unsupported search");
      if (response.statusCode() != 200) throw new IllegalStateException("AI service unavailable");
      outcome = Outcome.INVALID_RESPONSE;
      var json = mapper.readTree(response.body());
      if (json == null || !json.isObject()) throw new IllegalStateException("Invalid AI response");
      outcome = Outcome.SUCCESS;
      return json;
    } catch (InterruptedException e) {
      outcome = Outcome.INTERRUPTED;
      Thread.currentThread().interrupt();
      throw new IllegalStateException("AI request interrupted", e);
    } catch (IOException e) {
      if (e instanceof java.net.http.HttpTimeoutException) outcome = Outcome.TIMEOUT;
      else if (outcome != Outcome.INVALID_RESPONSE) outcome = Outcome.IO_ERROR;
      throw new IllegalStateException("AI service unavailable", e);
    } finally {
      timing.finish(operation, outcome);
    }
  }
}
