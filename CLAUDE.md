# mcpsample — MCP Server Reference Implementation

Reference implementation of an MCP server built on `com.lantz:mcpserver`.
Supports two transports selected by Spring Boot profile: **stdio** (default) and **http**.

Exposes two tools:
- **`hello_world`** — simplest possible tool; takes a `name`, returns `"Hello <name>!"`. Disabled by default (`tools.hello-world.enabled=false`).
- **`get_weather_forecast`** — current conditions + 3-day forecast via [wttr.in](https://wttr.in).

## Build

```bash
./gradlew bootJar
# → build/libs/mcpsample-1.0.0.jar  (~20 MB, self-contained)
```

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
      "args": ["-jar", "/Users/brian/git/mcpsample/build/libs/mcpsample-1.0.0.jar"]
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
src/main/java/com/lantz/mcpsample/
├── McpSampleApplication.java    @SpringBootApplication — standard boilerplate only
├── ToolProvider.java            @Component implementing McpToolProvider (both profiles)
├── StdioConfig.java             @Profile("stdio") — registers StdioMcpServer bean
└── HttpConfig.java              @Profile("http")  — McpController auto-configured

src/main/resources/
├── application.properties         banner off, logging, default profile = stdio
├── application-stdio.properties   spring.main.web-application-type=none
├── application-http.properties    server.port=8080
└── logback-spring.xml             CRITICAL: routes ALL logging to stderr (see below)
```

## Profile design

`spring-boot-starter-web` is on the classpath for both profiles, so `DispatcherServlet`
is always present. This means `McpAutoConfiguration` always registers `McpController`
(HTTP transport) and never auto-registers `StdioMcpServer`.

- **stdio profile** — `application-stdio.properties` sets `web-application-type=none`
  so no web server starts. `StdioConfig` explicitly registers `StdioMcpServer` as a
  `CommandLineRunner`, which blocks on stdin until the MCP client closes the connection.
- **http profile** — web server starts normally. `McpController` is auto-configured at
  `POST /mcp`. No explicit bean registration needed in `HttpConfig`.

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

**http** (start server first):
```bash
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http &

curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"test"}}}'

curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"hello_world","arguments":{"name":"Alice"}}}'

curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"London"}}}'
```

## Dependencies

| Dependency | Role |
|---|---|
| `com.lantz:mcpserver:1.5.0` | MCP protocol, both transports, auto-configuration |
| `spring-boot-starter-web` | Web server (HTTP profile) + shared Spring context |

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

    private ToolDefinition helloWorldTool() {
        return ToolDefinition.of(
            "hello_world",
            "Use this tool when the user wants to say hello or greet someone by name.",
            List.of(new ToolParameter("name", "The name to greet.")),
            prompt -> prompt.toLowerCase().contains("hello")
                || prompt.toLowerCase().contains("greet")
                || prompt.toLowerCase().contains("hello_world"),
            (args, memoryKey) -> {
                final String name = args.path("name").asText();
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
            (args, key) -> fetchWeather(args),
            true   // needsNarration — structured markdown report; router narrates via LLM
        );
    }
    // fetchWeather() calls https://wttr.in/{location}?format=j1
}
```

`findMcpTool`, `dispatchToolCall`, `getToolInfo`, and `buildInitializeResult` are provided
as default methods by `McpToolProvider` — no need to implement them.

## Adding more tools

Add another private method returning a `ToolDefinition` and include it in the `List.of()`
in `toolDefinitions()`. Both transports serve the updated list automatically — no other
changes needed.
