# mcpsample — MCP Server Reference Implementation

A minimal reference implementation showing how to build an MCP (Model Context Protocol)
server using the [`com.lantz:mcpserver`](../mcpserver) library.

Provides two tools:

- **`hello_world`** — the simplest possible tool: takes a name, returns `"Hello <name>!"`.
  Demonstrates the minimal `ToolDefinition` structure with no external dependencies.
  Result is returned verbatim (`needsNarration = false`).
  **Disabled by default** — enable with `tools.hello-world.enabled=true`.
- **`get_weather_forecast`** — returns current conditions and a 3-day forecast for any
  location using the free [wttr.in](https://wttr.in) API (no key required).
  Result is narrated by an LLM before being returned (`needsNarration = true`).

Supports two transports selected by Spring Boot profile:

| Profile | Transport | Use case |
|---|---|---|
| `stdio` (default) | stdin/stdout subprocess | Claude Code `command`-type MCP |
| `http` | HTTP server at `POST /mcp` | Claude Code `url`-type MCP, shared/remote servers |

---

## Requirements

- Java 21+
- Internet access (calls `wttr.in` for weather data)

---

## Quick start

### 1. Build

```bash
./gradlew bootJar
```

Produces `build/libs/mcpsample-1.0.0.jar` (~20 MB, self-contained).

---

## Stdio transport (default)

Claude Code spawns the JAR as a subprocess and communicates via **stdin/stdout**
(newline-delimited JSON-RPC 2.0). No network port required.

### Add to Claude Code

Edit `~/.claude/settings.json`:

```json
{
  "mcpServers": {
    "weather": {
      "command": "java",
      "args": ["-jar", "/full/path/to/mcpsample-1.0.0.jar"]
    }
  }
}
```

The `stdio` profile is active by default — no `--spring.profiles.active` flag needed.

### Test from the command line

```bash
# Initialize + list tools
printf '%s\n%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null

# Call the hello_world tool
printf '%s\n%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"hello_world","arguments":{"name":"Alice"}}}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null

# Call the weather tool
printf '%s\n%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"Sydney"}}}' \
  | java -jar build/libs/mcpsample-1.0.0.jar 2>/dev/null
```

### How it works

```
Claude Code  ──spawn──▶  java -jar mcpsample-1.0.0.jar
               stdin  →  JSON-RPC requests
               stdout ←  JSON-RPC responses
```

---

## HTTP transport

The server starts an embedded Tomcat on port 8080 and serves MCP JSON-RPC at `POST /mcp`.
Useful when the server runs on a separate machine, or when multiple clients share one instance.

### Start the server

```bash
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http
```

To use a different port:

```bash
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http --server.port=9090
```

### Add to Claude Code

Edit `~/.claude/settings.json`:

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

### Test from the command line

```bash
# Initialize
curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"test"}}}'

# List tools
curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'

# Call the hello_world tool
curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"hello_world","arguments":{"name":"Alice"}}}'

# Call the weather tool
curl -s -X POST http://localhost:8080/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"London"}}}'
```

### How it works

```
Claude Code  ──HTTP──▶  POST http://localhost:8080/mcp
                           JSON-RPC request body
                        ◀── JSON-RPC response body
```

---

## Tool: `hello_world`

The simplest possible MCP tool — no external calls, no configuration.

**Disabled by default.** Enable via property:

```properties
# application.properties
tools.hello-world.enabled=true
```

Or at launch:

```bash
java -jar mcpsample-1.0.0.jar --tools.hello-world.enabled=true
```

**Input**

| Parameter | Type | Description |
|---|---|---|
| `name` | string | The name to greet |

**Output** — `"Hello <name>!"`

**Sample prompts once connected:**
- *"Say hello to Alice"*
- *"Greet Bob"*

**Full tool definition:**

```java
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
        });  // needsNarration defaults to false — result is passed through verbatim
}
```

---

## Tool: `get_weather_forecast`

**Input**

| Parameter | Type | Description |
|---|---|---|
| `location` | string | City name, address, or landmark. Examples: `"London"`, `"Eiffel Tower"`, `"Sydney, Australia"` |

**Output** — Markdown text block containing:
- Current temperature, feels-like, description, humidity, wind speed/direction, visibility
- 3-day forecast: high/low temps, sunrise/sunset, midday conditions and rain chance

**Unit system** — controlled by `application.properties`:

```properties
# "us"     — Fahrenheit, mph, miles  (default)
# "metric" — Celsius, km/h, km
weather.units=us
```

**Sample output**
```
# Weather for London

## Current Conditions
- **Temperature:** 14°C (57°F)
- **Feels like:** 12°C
- **Description:** Partly Cloudy
- **Humidity:** 72%
- **Wind:** 18 km/h WSW
- **Visibility:** 10 km

## 3-Day Forecast

**2026-06-05**
- High: 16°C / Low: 10°C
- Sunrise: 04:52 AM
- Sunset: 09:10 PM
- Midday: Partly Cloudy, 15°C, 12% rain chance
...
```

Sample prompts once connected:
- *"What's the weather in Paris?"*
- *"Will it rain in Tokyo this week?"*
- *"What's the temperature in New York right now?"*

---

## How to add more tools

Implement `McpToolProvider.toolDefinitions()` to return multiple `ToolDefinition` instances.
Each carries its own name, description, parameter schemas, `hasTool` predicate, and executor:

```java
@Component
public class MyToolProvider implements McpToolProvider {

    @Override public String mcpServerName()    { return "my-service"; }
    @Override public String mcpServerVersion() { return "1.0.0"; }

    @Override
    public List<ToolDefinition> toolDefinitions() {
        return List.of(
            ToolDefinition.of(
                "tool_one",
                "Description shown to the LLM — be specific about when to use it.",
                List.of(new ToolParameter("param", "What the parameter means.")),
                prompt -> prompt.toLowerCase().contains("trigger word"),
                (args, memoryKey) -> {
                    String input = args.path("param").asText();
                    JsonNodeFactory f = JsonNodeFactory.instance;
                    return f.arrayNode().add(
                        f.objectNode().put("type", "text").put("text", "Result: " + input));
                }
            )
        );
    }
}
```

The library auto-discovers new tools via `toolDefinitions()` — no registration elsewhere needed.
Both transports serve the same tool list automatically.

---

## Architecture

```
com.lantz:mcpserver (library)
├── McpToolProvider   ← implement this interface
├── ToolDefinition    ← describe each tool here
├── StdioMcpServer    ← CommandLineRunner (stdio transport)
└── McpController     ← @RestController at POST /mcp (HTTP transport)

mcpsample (this project)
├── ToolProvider          ← McpToolProvider implementation (shared by both profiles)
├── StdioConfig           ← @Profile("stdio") — registers StdioMcpServer bean
├── HttpConfig            ← @Profile("http")  — HTTP transport via auto-configuration
└── McpSampleApplication  ← @SpringBootApplication entry point
```

Transport selection:

- **`stdio` profile** — `spring.main.web-application-type=none` disables the web server;
  `StdioConfig` registers `StdioMcpServer` explicitly (auto-config skips it when
  `spring-boot-starter-web` is on the classpath).
- **`http` profile** — web server starts normally; `McpAutoConfiguration` detects
  `DispatcherServlet` and registers `McpController` at `POST /mcp`.

---

## Dependencies

```groovy
implementation 'org.springframework.boot:spring-boot-starter-web'  // both transports
implementation 'com.lantz:mcpserver:1.2.0'                          // MCP protocol + auto-config
```

The `com.lantz:mcpserver` library must be published to local Maven first:
```bash
cd ../mcpserver && ./gradlew publishToMavenLocal
```
