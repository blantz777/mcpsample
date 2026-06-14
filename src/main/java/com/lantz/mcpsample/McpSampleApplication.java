package com.lantz.mcpsample;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * MCP Weather Forecast Server — stdio transport.
 *
 * <p>Run as: java -jar mcpsample-1.0.0.jar
 *
 * <p>Add to Claude Code (~/.claude/settings.json): { "mcpServers": { "weather": { "command":
 * "java", "args": ["-jar", "/path/to/mcpsample-1.0.0.jar"] } } }
 *
 * <p>The StdioMcpServer CommandLineRunner is auto-configured by com.lantz:mcpserver when
 * spring-webmvc is absent (spring.main.web-application-type=none). This class only needs to start
 * the Spring context.
 */
@SpringBootApplication
public final class McpSampleApplication {

  private McpSampleApplication() {}

  public static void main(final String[] args) {
    SpringApplication.run(McpSampleApplication.class, args);
  }
}
