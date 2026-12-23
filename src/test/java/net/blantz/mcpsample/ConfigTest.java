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

import static org.assertj.core.api.Assertions.assertThat;

import net.blantz.mcpserver.service.StdioMcpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

class ConfigTest {

  private final HttpConfig http = new HttpConfig();

  @Test
  void filterEnabledWhenKeySet() {
    FilterRegistrationBean<ApiKeyAuthFilter> reg = http.mcpApiKeyFilter("k", "X-Key");
    assertThat(reg.isEnabled()).isTrue();
    assertThat(reg.getFilter()).isNotNull();
    assertThat(reg.getUrlPatterns()).containsExactly("/mcp");
  }

  @Test
  void filterDisabledWhenKeyBlank() {
    assertThat(http.mcpApiKeyFilter("  ", "X-API-Key").isEnabled()).isFalse();
  }

  @Test
  void filterDisabledWhenKeyNull() {
    assertThat(http.mcpApiKeyFilter(null, "X-API-Key").isEnabled()).isFalse();
  }

  @Test
  void stdioConfigCreatesServer() {
    StdioMcpServer server = new StdioConfig().stdioMcpServer(new ToolProvider("us"));
    assertThat(server).isNotNull();
  }
}
