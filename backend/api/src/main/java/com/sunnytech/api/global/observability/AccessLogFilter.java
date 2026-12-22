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
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerMapping;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(name = "sunnytech.observability.file")
final class AccessLogFilter extends OncePerRequestFilter {
  private static final Set<String> METHODS =
      Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
  private static final Pattern EDGE_TRACE =
      Pattern.compile("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}");
  private static final Pattern ROUTE =
      Pattern.compile(
          "/api/v1/(?:[A-Za-z0-9_-]+|\\{[A-Za-z0-9_]+\\})(?:/(?:[A-Za-z0-9_-]+|\\{[A-Za-z0-9_]+\\}))*");
  private final boolean trustEdge;
  private final RollingFileAppender<String> file = new RollingFileAppender<>();

  AccessLogFilter(
      @Value("${sunnytech.observability.file}") String path,
      @Value("${sunnytech.observability.trust-edge:false}") boolean trustEdge) {
    this.trustEdge = trustEdge;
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

  private String traceId(HttpServletRequest request) {
    if (trustEdge) {
      var headers = request.getHeaders("X-Sunny-Trace");
      if (headers != null && headers.hasMoreElements()) {
        String value = headers.nextElement();
        if (!headers.hasMoreElements() && EDGE_TRACE.matcher(value).matches()) {
          return value.replace("-", "");
        }
      }
    }
    return newId();
  }

  private static String newId() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  private static String route(HttpServletRequest request) {
    Object value = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    return value instanceof String template
            && template.length() <= 160
            && ROUTE.matcher(template).matches()
        ? template
        : "UNMATCHED";
  }

  private static String exceptionName(HttpServletRequest request, Throwable failure) {
    // DispatcherServlet records exceptions resolved by @ExceptionHandler on the request.
    if (failure == null
        && request.getAttribute(DispatcherServlet.EXCEPTION_ATTRIBUTE)
            instanceof Throwable resolved) {
      failure = resolved;
    }
    if (failure == null) return "NONE";
    if (failure instanceof ServletException && failure.getCause() != null) {
      failure = failure.getCause();
    }
    String name = failure.getClass().getSimpleName();
    return name.matches("[A-Za-z][A-Za-z0-9_]{0,95}") ? name : "UnknownException";
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String trace = traceId(request);
    response.setHeader("X-Trace-Id", trace);
    String previous = MDC.get("trace_id");
    MDC.put("trace_id", trace);
    OperationLog.begin(trace, file::doAppend);
    long start = System.nanoTime();
    Throwable failure = null;
    try {
      chain.doFilter(request, response);
    } catch (ServletException | IOException | RuntimeException | Error e) {
      failure = e;
      throw e;
    } finally {
      OperationLog.end();
      if (previous == null) {
        MDC.remove("trace_id");
      } else {
        MDC.put("trace_id", previous);
      }
      String method = METHODS.contains(request.getMethod()) ? request.getMethod() : "OTHER";
      int status = failure == null || response.isCommitted() ? response.getStatus() : 500;
      long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
      file.doAppend(
          String.format(
              Locale.ROOT,
              "{\"trace_id\":\"%s\",\"method\":\"%s\",\"status\":%d,\"duration_ms\":%d,"
                  + "\"route\":\"%s\",\"exception\":\"%s\",\"event_id\":\"%s\",\"source\":\"spring\"}",
              trace,
              method,
              status,
              elapsed,
              route(request),
              exceptionName(request, failure),
              newId()));
    }
  }
}
