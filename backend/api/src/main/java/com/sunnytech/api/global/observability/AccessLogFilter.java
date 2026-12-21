package com.sunnytech.api.global.observability;

import ch.qos.logback.core.Context;
import ch.qos.logback.core.encoder.EchoEncoder;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy;
import ch.qos.logback.core.util.FileSize;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(name = "sunnytech.observability.file")
final class AccessLogFilter extends OncePerRequestFilter {
  private static final Set<String> METHODS =
      Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
  private final RollingFileAppender<String> file = new RollingFileAppender<>();

  AccessLogFilter(@Value("${sunnytech.observability.file}") String path) {
    if (path.isBlank()) {
      throw new IllegalArgumentException("Empty access log path");
    }
    // Dedicated appender: no application messages, exception text or MDC fields are forwarded.
    Context context = (Context) LoggerFactory.getILoggerFactory();
    file.setContext(context);
    file.setName("SUNNYTECH_ACCESS");
    file.setFile(path);
    file.setEncoder(new EchoEncoder<>());
    SizeAndTimeBasedRollingPolicy<String> policy = new SizeAndTimeBasedRollingPolicy<>();
    policy.setContext(context);
    policy.setParent(file);
    policy.setFileNamePattern(path + ".%d{yyyy-MM-dd}.%i");
    policy.setMaxFileSize(FileSize.valueOf("10MB"));
    policy.setMaxHistory(3);
    policy.setTotalSizeCap(FileSize.valueOf("50MB"));
    policy.start();
    file.setRollingPolicy(policy);
    file.start();
    if (!file.isStarted()) {
      throw new IllegalStateException("Could not start access log");
    }
  }

  @Override
  public void destroy() {
    file.stop();
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String trace = UUID.randomUUID().toString().replace("-", "");
    response.setHeader("X-Trace-Id", trace);
    String previous = MDC.get("trace_id");
    MDC.put("trace_id", trace);
    OperationLog.begin(trace, file::doAppend);
    long start = System.nanoTime();
    boolean completed = false;
    try {
      chain.doFilter(request, response);
      completed = true;
    } finally {
      OperationLog.end();
      if (previous == null) {
        MDC.remove("trace_id");
      } else {
        MDC.put("trace_id", previous);
      }
      String method = METHODS.contains(request.getMethod()) ? request.getMethod() : "OTHER";
      int status = completed || response.isCommitted() ? response.getStatus() : 500;
      long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
      file.doAppend(
          """
          {"trace_id":"%s","method":"%s","status":%s,"duration_ms":%s}"""
              .formatted(trace, method, status, elapsed));
    }
  }
}
