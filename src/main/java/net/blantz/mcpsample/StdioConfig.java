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

import net.blantz.mcpserver.config.McpToolProvider;
import net.blantz.mcpserver.service.StdioMcpServer;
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

  /** Creates the configuration; Spring instantiates it when the {@code stdio} profile is active. */
  public StdioConfig() {}

  /**
   * Registers the {@link StdioMcpServer} bean that drives the stdio transport.
   *
   * <p>{@code StdioMcpServer} is a {@code CommandLineRunner} that blocks on stdin, reading JSON-RPC
   * requests and writing responses to stdout, until the client closes the connection.
   *
   * @param tools the tool provider supplying this server's tool definitions
   * @return a new {@link StdioMcpServer} wired to {@code tools}
   */
  @Bean
  public StdioMcpServer stdioMcpServer(final McpToolProvider tools) {
    return new StdioMcpServer(tools);
  }
}
