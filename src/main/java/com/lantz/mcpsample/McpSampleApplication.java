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
 * <p>In the {@code stdio} profile, {@link StdioConfig} registers the StdioMcpServer command-line
 * runner (spring-webmvc is on the classpath for the {@code http} profile, so nothing is
 * auto-configured for stdio). This class only needs to start the Spring context.
 */
@SpringBootApplication
public final class McpSampleApplication {

  private McpSampleApplication() {}

  /**
   * Boots the Spring context. The active profile (default {@code stdio}, or {@code http} via {@code
   * --spring.profiles.active=http}) determines which transport config class registers the MCP
   * server.
   *
   * @param args command-line arguments, forwarded to {@link SpringApplication#run}
   */
  public static void main(final String[] args) {
    SpringApplication.run(McpSampleApplication.class, args);
  }
}
