package com.sunnytech.api.forecast;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final ObjectMapper mapper;
  private final String base;
  private final String token;

  public AiClient(Environment env, ObjectMapper mapper) {
    this.mapper = mapper;
    base = env.getProperty("AI_SERVICE_URL", "http://127.0.0.1:8000").replaceAll("/+$", "");
    token = env.getProperty("AI_SERVICE_TOKEN", "").strip();
  }

  public JsonNode post(String path, Object body) {
    if (token.isEmpty() || !path.matches("/internal/v1/[a-z-]+"))
      throw new IllegalStateException("AI service unavailable");
    try {
      var request =
          HttpRequest.newBuilder(URI.create(base + path))
              .timeout(Duration.ofSeconds(10))
              .header("Content-Type", "application/json")
              .header("Authorization", "Bearer " + token)
              .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
              .build();
      var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() == 422 && path.equals("/internal/v1/search-conditions"))
        throw new IllegalArgumentException("Unsupported search");
      if (response.statusCode() != 200) throw new IllegalStateException("AI service unavailable");
      var json = mapper.readTree(response.body());
      if (json == null || !json.isObject()) throw new IllegalStateException("Invalid AI response");
      return json;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("AI request interrupted", e);
    } catch (IOException e) {
      throw new IllegalStateException("AI service unavailable", e);
    }
  }
}
