package com.sunnytech.api.global.security;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
public class SessionSecurityConfiguration {
  @Bean
  @Profile({"perf", "monitoring"})
  @Order(1)
  SecurityFilterChain prometheusSecurity(HttpSecurity http) throws Exception {
    return http.securityMatcher(
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.GET, "/actuator/prometheus"))
        .authorizeHttpRequests(config -> config.anyRequest().permitAll())
        .build();
  }

  @Bean
  HttpSessionSecurityContextRepository sessionSecurityContextRepository() {
    return new HttpSessionSecurityContextRepository();
  }

  @Bean
  HttpSessionCsrfTokenRepository csrfTokenRepository() {
    return new HttpSessionCsrfTokenRepository();
  }

  @Bean
  SessionAuthenticationStrategy sessionAuthenticationStrategy(
      HttpSessionCsrfTokenRepository csrfTokens) {
    // Successful login rotates the session ID and invalidates the pre-login CSRF token.
    return new CompositeSessionAuthenticationStrategy(
        List.of(
            new ChangeSessionIdAuthenticationStrategy(),
            new CsrfAuthenticationStrategy(csrfTokens)));
  }

  @Bean
  SecurityFilterChain apiSecurity(
      HttpSecurity http,
      HttpSessionSecurityContextRepository contexts,
      HttpSessionCsrfTokenRepository csrfTokens,
      @Value("${sunnytech.security.allowed-origins:}") String allowedOrigins)
      throws Exception {
    CorsConfiguration cors = new CorsConfiguration();
    cors.setAllowedOrigins(
        Arrays.stream(allowedOrigins.split(","))
            .map(String::strip)
            .filter(origin -> !origin.isEmpty())
            .toList());
    cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(List.of("Content-Type", "X-CSRF-TOKEN", "Idempotency-Key"));
    cors.setAllowCredentials(true);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/**", cors);
    var logoutRequest =
        PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.DELETE, "/api/v1/sessions/current");
    var aiReadRequest =
        new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/ai/search"),
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/plants/{plantId}/simulation"));
    var plantAdminRequest =
        new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/admin/plants/{plantId}/valuations"),
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/admin/plants"),
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, "/api/v1/admin/plants/{plantId}/photo"),
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.PATCH, "/api/v1/admin/plants/{plantId}"),
            PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.DELETE, "/api/v1/admin/plants/{plantId}"));
    var importRequest =
        PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, "/api/v1/admin/data/imports");
    var issuanceRequest =
        PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, "/api/v1/admin/plants/{plantId}/issuance");
    var tradeRequest =
        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/trades");
    var settlementRunRequest =
        PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, "/api/v1/admin/settlements/{plantId}/{month}/runs");
    var trustResolver = new AuthenticationTrustResolverImpl();

    return http.cors(config -> config.configurationSource(source))
        .csrf(
            config ->
                config
                    .csrfTokenRepository(csrfTokens)
                    .ignoringRequestMatchers(
                        aiReadRequest,
                        request ->
                            "POST".equals(request.getMethod())
                                && "/api/v1/members"
                                    .equals(
                                        request.getServletPath().isEmpty()
                                            ? request
                                                .getRequestURI()
                                                .substring(request.getContextPath().length())
                                            : request.getServletPath()),
                        // Anonymous requests to protected mutations return 401 before requiring
                        // CSRF.
                        request ->
                            (logoutRequest.matches(request)
                                    || plantAdminRequest.matches(request)
                                    || importRequest.matches(request)
                                    || issuanceRequest.matches(request)
                                    || tradeRequest.matches(request)
                                    || settlementRunRequest.matches(request))
                                && !trustResolver.isAuthenticated(
                                    SecurityContextHolder.getContext().getAuthentication())))
        .securityContext(config -> config.securityContextRepository(contexts))
        .requestCache(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .exceptionHandling(
            config ->
                config
                    .authenticationEntryPoint(
                        (request, response, exception) -> writeError(response, 401, "UNAUTHORIZED"))
                    .accessDeniedHandler(
                        (request, response, exception) ->
                            writeError(
                                response,
                                403,
                                exception
                                        instanceof
                                        org.springframework.security.web.csrf.CsrfException
                                    ? "INVALID_CSRF_TOKEN"
                                    : "FORBIDDEN")))
        .authorizeHttpRequests(
            config ->
                config
                    .requestMatchers(aiReadRequest)
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET, "/api/v1/plants/*/analysis", "/api/v1/market/smp")
                    .permitAll()
                    .requestMatchers("/error")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/csrf",
                        "/api/v1/plants",
                        "/api/v1/plants/*",
                        "/api/v1/plants/*/generation",
                        "/api/v1/plants/*/photo",
                        "/api/v1/plants/*/prices",
                        "/api/v1/plants/*/revenue")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/market/rec")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/members",
                        "/api/v1/sessions",
                        "/api/v1/passkeys/login/options",
                        "/api/v1/passkeys/login/verify")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/members/me")
                    .hasAnyRole("USER", "ADMIN")
                    .requestMatchers(logoutRequest)
                    .hasAnyRole("USER", "ADMIN")
                    .requestMatchers(tradeRequest)
                    .hasRole("USER")
                    .requestMatchers("/api/v1/admin/reconciliation")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/v1/admin/plants")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.PATCH, "/api/v1/admin/plants/*/trading-status")
                    .hasRole("ADMIN")
                    .requestMatchers(settlementRunRequest)
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/admin/data/imports/*")
                    .hasRole("ADMIN")
                    .requestMatchers(plantAdminRequest, issuanceRequest, importRequest)
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/admin/settlement-runs/*")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.HEAD, "/api/v1/admin/settlement-runs/*")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/accounts/me")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.HEAD, "/api/v1/accounts/me")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.GET, "/api/v1/dividends/*")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.HEAD, "/api/v1/dividends/*")
                    .hasRole("USER")
                    .requestMatchers(
                        HttpMethod.GET, "/api/v1/trades", "/api/v1/accounts/me/transactions")
                    .hasRole("USER")
                    .requestMatchers(
                        HttpMethod.HEAD, "/api/v1/trades", "/api/v1/accounts/me/transactions")
                    .hasRole("USER")
                    .requestMatchers(
                        HttpMethod.GET, "/api/v1/portfolio", "/api/v1/portfolio/holdings")
                    .hasRole("USER")
                    .requestMatchers(
                        HttpMethod.HEAD, "/api/v1/portfolio", "/api/v1/portfolio/holdings")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.GET, "/api/v1/dividends")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.HEAD, "/api/v1/dividends")
                    .hasRole("USER")
                    .anyRequest()
                    .authenticated())
        .build();
  }

  private static void writeError(HttpServletResponse response, int status, String code)
      throws java.io.IOException {
    response.setStatus(status);
    response.setContentType("application/json");
    response.getWriter().write("{\"code\":\"" + code + "\"}");
  }
}
