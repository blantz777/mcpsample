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
