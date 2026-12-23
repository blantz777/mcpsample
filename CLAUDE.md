# mcpsample — MCP Server Reference Implementation

Reference implementation of an MCP server built on `net.blantz:mcpserver`.
Supports two transports selected by Spring Boot profile: **stdio** (default) and **http**.

Exposes two tools:
- **`hello_world`** — simplest possible tool; takes an optional `name` (defaults to `"Stranger"`), returns `"Hello <name>!"`. Disabled by default (`tools.hello-world.enabled=false`).
- **`get_weather_forecast`** — current conditions + 3-day forecast via [Open-Meteo](https://open-meteo.com).

## Build

```bash
./gradlew bootJar
# → build/libs/mcpsample-1.0.0.jar  (~20 MB, self-contained)
```

`check` runs Spotless, PMD and the JaCoCo LINE/BRANCH ≥ 0.95 gate from `net.blantz.app-conventions`
(only `McpSampleApplication` is excluded). Through the composite build:
`cd ~/git/ai/cluster-build && ./check-all.sh mcpsample` (or `./check-all.sh mcpserver` to include it
with every other mcpserver consumer). Ai-router bundles this jar as its stdio weather server.

## Run

```bash
# stdio (default) — reads JSON-RPC from stdin, writes to stdout
java -jar build/libs/mcpsample-1.0.0.jar

# http — serves MCP JSON-RPC at POST /mcp on port 8080
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http
```

## Add to Claude Code

**stdio** — Claude Code spawns the JAR as a subprocess:

```json
{
  "mcpServers": {
    "weather": {
      "command": "java",
      "args": ["-jar", "/Users/brian/git/ai/mcpsample/build/libs/mcpsample-1.0.0.jar"]
    }
  }
}
```

**http** — start the server first, then point Claude Code at it:

```json
{
  "mcpServers": {
    "weather": {
      "type": "http",
      "url": "http://localhost:8080/mcp",
      "timeout": 30000
    }
  }
}
```

## Source layout

```
src/main/java/net/blantz/mcpsample/
├── McpSampleApplication.java    @SpringBootApplication — standard boilerplate only
├── ToolProvider.java            @Component implementing McpToolProvider (both profiles)
├── Utils.java                   Open-Meteo geocoding/forecast fetch + markdown formatting
├── StdioConfig.java             @Profile("stdio") — registers StdioMcpServer bean
├── HttpConfig.java              @Profile("http")  — McpController auto-configured; registers
│                                 ApiKeyAuthFilter when mcp.api-key is set
└── ApiKeyAuthFilter.java        Servlet filter — rejects /mcp requests missing/mismatching
                                  the configured API-key header (401 Unauthorized)

src/main/resources/
├── application.properties         banner off, logging, default profile = stdio
├── application-stdio.properties   spring.main.web-application-type=none
├── application-http.properties    server.port=8080
└── logback-spring.xml             CRITICAL: routes ALL logging to stderr (see below)
```

## Profile design

`spring-boot-starter-webmvc` is on the classpath for both profiles, so `DispatcherServlet`
is always present. This means `McpAutoConfiguration` always registers `McpController`
(HTTP transport) and never auto-registers `StdioMcpServer`.

- **stdio profile** — `application-stdio.properties` sets `web-application-type=none`
  so no web server starts. `StdioConfig` explicitly registers `StdioMcpServer` as a
  `CommandLineRunner`, which blocks on stdin until the MCP client closes the connection.
- **http profile** — web server starts normally. `McpController` is auto-configured at
  `POST /mcp`. No explicit bean registration needed in `HttpConfig`.

The protocol is handled by mcpserver on the official MCP Java SDK: HTTP negotiates 2025-03-26 /
2025-06-18 / 2025-11-25 and requires an `Mcp-Session-Id` after `initialize`; stdio also accepts
2024-11-05.

## HTTP API-key auth (optional)

`/mcp` is open by default under the http profile. Setting `mcp.api-key` to a non-blank
value makes `HttpConfig` register `ApiKeyAuthFilter` on `/mcp`, requiring every request to
carry a matching header (default `X-API-Key`, overridable via `mcp.api-key-header`).
Requests missing or mismatching the header get `401 Unauthorized`. Demonstrates connecting
an authenticated client — e.g. `net.blantz:mcpclient`'s `ExternalMcpRegistry` with
`mcp.http.servers[N].headers[M]=X-API-Key: <key>`.

## Why logging must go to stderr

The MCP stdio transport reads the subprocess stdout as a stream of JSON-RPC messages.
Spring Boot's default Logback configuration writes to `System.out`, contaminating the
stream with lines like:

```
2026-06-05T13:23:40.821-04:00  WARN ... --- [...] ...
```

Jackson reads `2026` as a JSON integer, then finds `-` and throws
`JsonParseException: Unexpected character ('-')`.

`logback-spring.xml` fixes this with `<target>System.err</target>` on the console
appender, keeping stdout exclusively for JSON-RPC. This only matters for the stdio
profile but applies to both since it is in the shared logback config.

## How it works

**stdio:**
```
Claude Code
  ↓ spawns as subprocess
java -jar mcpsample-1.0.0.jar
  │
  ├── Spring Boot starts (web server disabled by stdio profile)
  ├── ToolProvider @Component registered
  ├── StdioConfig @Profile("stdio") registers StdioMcpServer
  └── StdioMcpServer CommandLineRunner started
        ├── stdin  ← JSON-RPC requests
        └── stdout → JSON-RPC responses
```

**http:**
```
Claude Code  ──HTTP POST /mcp──▶  java -jar mcpsample-1.0.0.jar --spring.profiles.active=http
                                    │
                                    ├── Spring Boot starts (Tomcat on :8080)
                                    ├── ToolProvider @Component registered
                                    └── McpController auto-configured at POST /mcp
```

## Smoke tests

**stdio:**
```bash
# Initialize
echo '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"test"}}}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null

# Call the hello_world tool
printf '%s\n%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"hello_world","arguments":{"name":"Alice"}}}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null

# Call the weather tool
printf '%s\n%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"London"}}}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null
```

**http** (start server first). Streamable HTTP needs `Accept: application/json,
text/event-stream` on every request, and the `Mcp-Session-Id` returned by `initialize` on every
later one (400 without it); responses arrive as SSE `data:` lines:
```bash
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http &

H=(-H "Content-Type: application/json" -H "Accept: application/json, text/event-stream")
SID=$(curl -si -X POST http://localhost:8080/mcp "${H[@]}" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}' \
  | awk -F': ' 'tolower($1)=="mcp-session-id"{print $2}' | tr -d '\r')

curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'

curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"London"}}}'
```

## Dependencies

| Dependency | Role |
|---|---|
| `net.blantz:mcpserver:2.1.1-SNAPSHOT` | MCP protocol (official MCP Java SDK), both transports, auto-configuration |
| `spring-boot-starter-webmvc` | Web server (HTTP profile) + shared Spring context |

## ToolProvider

Shared between both profiles — no `@Profile` annotation. Returns tool definitions based on configuration:

```java
@Component
public class ToolProvider implements McpToolProvider {

    @Value("${tools.hello-world.enabled:false}")
    private boolean helloWorldEnabled;

    @Override public String mcpServerName()    { return "weather-service"; }
    @Override public String mcpServerVersion() { return "1.0.0"; }

    @Override
    public List<ToolDefinition> toolDefinitions() {
        List<ToolDefinition> tools = new ArrayList<>();
        tools.add(weatherTool());
        if (helloWorldEnabled) tools.add(helloWorldTool());
        return tools;
    }

    private static final String DEFAULT_GREETEE = "Stranger";

    private ToolDefinition helloWorldTool() {
        return ToolDefinition.of(
            "hello_world",
            "Use this tool when the user wants to say hello or greet someone by name. "
                + "The name is optional — if omitted, greets \"" + DEFAULT_GREETEE + "\".",
            List.of(new ToolParameter(
                "name",
                "The name to greet. Optional — defaults to \"" + DEFAULT_GREETEE + "\" if omitted.",
                true)),
            prompt -> prompt.toLowerCase(Locale.ROOT).contains("hello")
                || prompt.toLowerCase(Locale.ROOT).contains("greet")
                || prompt.toLowerCase(Locale.ROOT).contains("hello_world"),
            (args, memoryKey) -> {
                final String name = args.path("name").asText(DEFAULT_GREETEE).strip();
                final JsonNodeFactory f = JsonNodeFactory.instance;
                return f.arrayNode().add(f.objectNode().put("type", "text").put("text", "Hello " + name + "!"));
            });
        // needsNarration defaults to false — result returned verbatim to the client
    }

    private ToolDefinition weatherTool() {
        return ToolDefinition.of(
            "get_weather_forecast",
            "Use this tool whenever the user asks about the weather...",
            List.of(new ToolParameter("location", "City name or landmark.")),
            prompt -> prompt.toLowerCase().contains("weather") || ...,
            (args, key) -> utils.fetchWeather(location)
        );   // needsNarration() stays false — the markdown report is returned as-is
    }
    // Utils.fetchWeather() geocodes via geocoding-api.open-meteo.com, then fetches
    // current conditions + 3-day forecast via api.open-meteo.com (no API key needed)
}
```

`findMcpTool`, `dispatchToolCall`, `getToolInfo`, and `buildInitializeResult` are provided
as default methods by `McpToolProvider` — no need to implement them.

## Adding more tools

Add another private method returning a `ToolDefinition` and include it in the `List.of()`
in `toolDefinitions()`. Both transports serve the updated list automatically — no other
changes needed.

## Licence headers

Every new file carries the licence notice (cluster-build#55; the rule is in `~/git/ai/CLAUDE.md`,
"Licence headers on every new file"). Java: Spotless adds it on compile. Shell, Python, JavaScript
and TypeScript: add `# SPDX-License-Identifier: GPL-3.0-or-later` and
`# Copyright (C) 2026 Brian Lantz` (`//` in JS/TS) after any `#!` line, or run
`python3 ../cluster-build/ops/lint/licence_headers.py apply .`. CI's lint fails a push without them.
