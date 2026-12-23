# mcpsample — MCP Server Reference Implementation

A minimal reference implementation showing how to build an MCP (Model Context Protocol)
server using the [`net.blantz:mcpserver`](../mcpserver) library.

Provides two tools:

- **`hello_world`** — the simplest possible tool: takes an optional name (defaults to
  `"Stranger"`), returns `"Hello <name>!"`. Demonstrates the minimal `ToolDefinition`
  structure with no external dependencies. Result is returned verbatim (`needsNarration = false`).
  **Disabled by default** — enable with `tools.hello-world.enabled=true`.
- **`get_weather_forecast`** — returns current conditions and a 3-day forecast for any
  location using the free [Open-Meteo](https://open-meteo.com) API (no key required).
  Returns a Markdown report; like `hello_world` it keeps the default `needsNarration = false`.

Supports two transports selected by Spring Boot profile:

| Profile | Transport | Use case |
|---|---|---|
| `stdio` (default) | stdin/stdout subprocess | Claude Code `command`-type MCP |
| `http` | HTTP server at `POST /mcp` | Claude Code `url`-type MCP, shared/remote servers |

---

## Requirements

- Java 27+
- Internet access (calls Open-Meteo's geocoding and forecast APIs for weather data)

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

### Optional API-key auth

`/mcp` is open by default under the http profile. To require a header on every request,
set `mcp.api-key` (and optionally `mcp.api-key-header`, default `X-API-Key`):

```bash
java -jar build/libs/mcpsample-1.0.0.jar --spring.profiles.active=http \
  --mcp.api-key=my-secret-key
```

Requests without a matching header get `401 Unauthorized`. Clients built on
`net.blantz:mcpclient` authenticate via `mcp.http.servers[N].headers[M]=X-API-Key: <key>`.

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

Streamable HTTP (implemented by mcpserver on the official MCP Java SDK) needs `Accept:
application/json, text/event-stream` on every request and the `Mcp-Session-Id` returned by
`initialize` on every later one (400 without it). Responses arrive as SSE `data:` lines.

```bash
H=(-H "Content-Type: application/json" -H "Accept: application/json, text/event-stream")

# Initialize and capture the session id
SID=$(curl -si -X POST http://localhost:8080/mcp "${H[@]}" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}' \
  | awk -F': ' 'tolower($1)=="mcp-session-id"{print $2}' | tr -d '\r')
curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'

# List tools
curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

# Call the hello_world tool (needs tools.hello-world.enabled=true)
curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"hello_world","arguments":{"name":"Alice"}}}'

# Call the weather tool
curl -s -X POST http://localhost:8080/mcp "${H[@]}" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_weather_forecast","arguments":{"location":"London"}}}'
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
| `name` | string | The name to greet. Optional — defaults to `"Stranger"` if omitted. |

**Output** — `"Hello <name>!"` (or `"Hello Stranger!"` if no name was given)

**Sample prompts once connected:**
- *"Say hello to Alice"*
- *"Greet Bob"*
- *"Say hello"* (greets "Stranger")

**Full tool definition:**

```java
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
- 3-day forecast: high/low temps, description, precipitation chance, sunrise/sunset

**Unit system** — controlled by `application.properties`:

```properties
# "us"     — Fahrenheit, mph, miles  (default)
# "metric" — Celsius, km/h, km
weather.units=us
```

**Sample output**
```
# Weather for London, United Kingdom

## Current Conditions
- **Temperature:** 57°F
- **Feels like:** 54°F
- **Description:** Partly cloudy
- **Humidity:** 72%
- **Wind:** 11 mph from WSW
- **Visibility:** 6 mi

## 3-Day Forecast

**2026-06-05**
- High: 61°F / Low: 50°F
- Partly cloudy
- Precip chance: 12%
- Sunrise: 2026-06-05T04:52 / Sunset: 2026-06-05T21:10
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
net.blantz:mcpserver (library)
├── McpToolProvider   ← implement this interface
├── ToolDefinition    ← describe each tool here
├── StdioMcpServer    ← CommandLineRunner (stdio transport)
└── McpController     ← @RestController at POST /mcp (HTTP transport)

mcpsample (this project)
├── ToolProvider          ← McpToolProvider implementation (shared by both profiles)
├── Utils                 ← Open-Meteo geocoding/forecast fetch + markdown formatting
├── StdioConfig           ← @Profile("stdio") — registers StdioMcpServer bean
├── HttpConfig            ← @Profile("http")  — HTTP transport + optional API-key filter
├── ApiKeyAuthFilter      ← servlet filter guarding /mcp when mcp.api-key is set
└── McpSampleApplication  ← @SpringBootApplication entry point
```

Transport selection:

- **`stdio` profile** — `spring.main.web-application-type=none` disables the web server;
  `StdioConfig` registers `StdioMcpServer` explicitly (auto-config skips it when
  `spring-boot-starter-webmvc` is on the classpath).
- **`http` profile** — web server starts normally; `McpAutoConfiguration` detects
  `DispatcherServlet` and registers `McpController` at `POST /mcp`.

---

## Dependencies

```groovy
implementation 'org.springframework.boot:spring-boot-starter-webmvc'  // both transports
implementation 'net.blantz:mcpserver:2.1.1-SNAPSHOT'                 // MCP protocol + auto-config
```

Build through the composite build, which substitutes mcpserver's source:
`cd ~/git/ai/cluster-build && ./check-all.sh mcpsample`. Built on its own, this repo resolves the
library snapshots from the Forgejo Maven registry (credentials `forgejoMavenUser` /
`forgejoMavenToken` in `~/.gradle/gradle.properties`).

## Exploring the codebase

This project has an [Understand Anything](https://github.com/Egonex-AI/Understand-Anything)
knowledge graph checked into `.ua/`, mapping its architecture, layers, and a guided tour of the
source. To browse it, run:

```bash
npx https://github.com/Egonex-AI/Understand-Anything/releases/latest/download/understand-anything-viewer.tgz /path/to/mcpsample
```

This starts a local dashboard server and prints a one-time tokenized URL to open in your
browser (the token is generated fresh per run, so there's no fixed link to bookmark here).

## Licence

This project is licensed under the GNU General Public License, version 3 or later (GPL-3.0-or-later). See [LICENSE](LICENSE).
