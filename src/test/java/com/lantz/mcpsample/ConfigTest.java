package com.lantz.mcpsample;

import static org.assertj.core.api.Assertions.assertThat;

import com.lantz.mcpserver.service.StdioMcpServer;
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
