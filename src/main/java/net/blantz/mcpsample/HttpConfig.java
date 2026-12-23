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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Activates the HTTP MCP transport.
 *
 * <p>Run with: java -jar mcpsample-1.0.0.jar --spring.profiles.active=http
 *
 * <p>McpController is auto-configured by McpAutoConfiguration when DispatcherServlet is present
 * (spring-boot-starter-web), so no explicit bean registration is needed. The server listens on the
 * port configured by server.port (default 8080).
 *
 * <p>Optional API-key auth: set {@code mcp.api-key} (and optionally {@code mcp.api-key-header},
 * default {@code X-API-Key}) to require that header on every {@code /mcp} request. Left unset by
 * default, so the endpoint is open. Clients built on {@code net.blantz:mcpclient} authenticate via
 * {@code mcp.http.servers[N].headers[M]=X-API-Key: <key>}.
 *
 * <p>Add to Claude Code (~/.claude/settings.json): { "mcpServers": { "weather": { "type": "http",
 * "url": "http://localhost:8080/mcp" } } }
 */
@Configuration
@Profile("http")
public class HttpConfig {

  /** Creates the configuration; Spring instantiates it when the {@code http} profile is active. */
  public HttpConfig() {}

  /**
   * Registers the API-key filter on {@code /mcp}, but only when {@code mcp.api-key} is configured
   * to a non-blank value. When unset the registration is disabled, leaving the endpoint open.
   *
   * @param apiKey the expected API key; blank disables auth
   * @param headerName the header carrying the key (default {@code X-API-Key})
   * @return the filter registration
   */
  @Bean
  public FilterRegistrationBean<ApiKeyAuthFilter> mcpApiKeyFilter(
      @Value("${mcp.api-key:}") final String apiKey,
      @Value("${mcp.api-key-header:X-API-Key}") final String headerName) {
    final boolean enabled = apiKey != null && !apiKey.isBlank();
    final FilterRegistrationBean<ApiKeyAuthFilter> registration = new FilterRegistrationBean<>();
    registration.setFilter(new ApiKeyAuthFilter(apiKey, headerName));
    registration.addUrlPatterns("/mcp");
    registration.setEnabled(enabled);
    return registration;
  }
}
