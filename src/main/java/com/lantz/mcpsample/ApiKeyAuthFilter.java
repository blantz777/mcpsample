package com.lantz.mcpsample;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Servlet filter that guards the HTTP MCP endpoint with a static API key.
 *
 * <p>Requests must carry the configured header (default {@code X-API-Key}) with a value matching
 * the configured key. Requests missing or mismatching the header receive {@code 401 Unauthorized}.
 *
 * <p>This filter is only registered (via {@link HttpConfig}) when {@code mcp.api-key} is set to a
 * non-blank value, so the default reference server remains open and existing smoke tests are
 * unaffected. It demonstrates connecting an authenticated client — e.g. the {@code
 * com.lantz:mcpclient} {@code ExternalMcpRegistry} with {@code
 * mcp.http.servers[N].headers[M]=X-API-Key: <key>}.
 */
public class ApiKeyAuthFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthFilter.class);

  private final String apiKey;
  private final String headerName;

  /**
   * Creates the filter.
   *
   * @param apiKey the expected API-key value; callers must ensure this is non-blank
   * @param headerName the HTTP header carrying the key, e.g. {@code "X-API-Key"}
   */
  public ApiKeyAuthFilter(final String apiKey, final String headerName) {
    super();
    this.apiKey = apiKey;
    this.headerName = headerName;
  }

  @Override
  protected void doFilterInternal(
      final HttpServletRequest request,
      final HttpServletResponse response,
      final FilterChain filterChain)
      throws ServletException, IOException {
    final String provided = request.getHeader(headerName);
    if (apiKey.equals(provided)) {
      filterChain.doFilter(request, response);
    } else {
      log.warn(
          "ApiKeyAuthFilter: rejected {} {} — missing or invalid {}",
          request.getMethod(),
          request.getRequestURI(),
          headerName);
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/json");
      response.setCharacterEncoding("UTF-8");
      try {
        response
            .getWriter()
            .write("{\"error\":\"unauthorized: missing or invalid " + headerName + " header\"}");
      } catch (final IOException e) {
        log.warn(
            "ApiKeyAuthFilter: failed to write error response for {} {} — {}",
            request.getMethod(),
            request.getRequestURI(),
            headerName,
            e);
      }
    }
  }
}
