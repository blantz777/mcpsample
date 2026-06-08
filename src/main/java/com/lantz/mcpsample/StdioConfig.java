package com.lantz.mcpsample;

import com.lantz.mcpserver.config.McpToolProvider;
import com.lantz.mcpserver.service.StdioMcpServer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Activates the stdio MCP transport.
 *
 * <p>Run with: java -jar mcpsample-1.0.0.jar --spring.profiles.active=stdio
 *
 * <p>StdioMcpServer is not auto-configured when spring-webmvc is on the classpath
 * (McpAutoConfiguration uses @ConditionalOnMissingClass for DispatcherServlet), so this config
 * registers it explicitly for the stdio profile.
 */
@Configuration
@Profile("stdio")
public class StdioConfig {

  @Bean
  public StdioMcpServer stdioMcpServer(final McpToolProvider tools) {
    return new StdioMcpServer(tools);
  }
}
