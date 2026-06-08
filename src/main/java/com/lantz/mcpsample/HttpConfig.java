package com.lantz.mcpsample;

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
 * <p>Add to Claude Code (~/.claude/settings.json): { "mcpServers": { "weather": { "type": "http",
 * "url": "http://localhost:8080/mcp" } } }
 */
@Configuration
@Profile("http")
public class HttpConfig {}
