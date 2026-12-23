/*
 * Copyright (C) 2026 Brian Lantz
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
package net.blantz.mcpsample;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * net.blantz:mcpclient} {@code ExternalMcpRegistry} with {@code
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
    final boolean matches =
        java.security.MessageDigest.isEqual(
            apiKey.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            provided == null
                ? new byte[0]
                : provided.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    if (matches) {
      filterChain.doFilter(request, response);
    } else {
      log.warn(
          "ApiKeyAuthFilter: rejected {} {} — missing or invalid {}",
          request.getMethod(),
          request.getRequestURI(),
          headerName);
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/json");
      response.setCharacterEncoding(StandardCharsets.UTF_8.name());
      response
          .getWriter()
          .write("{\"error\":\"unauthorized: missing or invalid " + headerName + " header\"}");
    }
  }
}
