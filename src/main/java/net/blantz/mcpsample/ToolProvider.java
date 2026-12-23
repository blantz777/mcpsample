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

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import java.util.Locale;
import net.blantz.mcp.api.ToolDefinition;
import net.blantz.mcp.api.ToolParameter;
import net.blantz.mcpserver.config.McpToolProvider;
import org.springframework.stereotype.Component;

/**
 * MCP tool provider exposing the weather forecast and hello world tools.
 *
 * <p>Weather uses Open-Meteo (https://open-meteo.com) — free, no API key, ~100-300 ms responses.
 * Two calls: geocoding-api.open-meteo.com resolves the location to lat/lon, then api.open-meteo.com
 * returns current conditions and a 3-day daily forecast.
 */
@Component
public class ToolProvider implements McpToolProvider {

  final Utils utils;

  /**
   * Creates the provider; Spring populates {@code @Value} fields after construction.
   *
   * @param unitSystem unit system for weather reports, from the {@code weather.units} property
   *     ({@code "metric"} or anything else for US units)
   */
  // @Autowired: with a second (test) constructor, Spring no longer picks this one by itself.
  @org.springframework.beans.factory.annotation.Autowired
  public ToolProvider(
      @org.springframework.beans.factory.annotation.Value("${weather.units:us}")
          final String unitSystem) {
    this(new Utils(unitSystem));
  }

  /**
   * Test seam: creates the provider around a supplied {@link Utils}.
   *
   * @param utils the weather helper to delegate to
   */
  ToolProvider(final Utils utils) {
    this.utils = utils;
  }

  /** When {@code false} (default), the hello_world tool is not registered. */
  @org.springframework.beans.factory.annotation.Value("${tools.hello-world.enabled:false}")
  private boolean helloWorldEnabled;

  @Override
  public String mcpServerName() {
    return "weather-service";
  }

  @Override
  public String mcpServerVersion() {
    return "1.0.0";
  }

  @Override
  public List<ToolDefinition> toolDefinitions() {
    List<ToolDefinition> tools = new java.util.ArrayList<>();
    tools.add(weatherTool());
    if (helloWorldEnabled) tools.add(helloWorldTool());
    return tools;
  }

  /** Name used when the (optional) {@code name} argument is omitted or blank. */
  private static final String DEFAULT_GREETEE = "Stranger";

  private ToolDefinition helloWorldTool() {
    return ToolDefinition.of(
        "hello_world",
        "Use this tool when the user wants to say hello or greet someone by name. "
            + "The name is optional — if omitted, greets \""
            + DEFAULT_GREETEE
            + "\".",
        List.of(
            new ToolParameter(
                "name",
                "The name to greet. Optional — defaults to \"" + DEFAULT_GREETEE + "\" if omitted.",
                true)),
        prompt ->
            prompt.toLowerCase(Locale.ROOT).contains("hello")
                || prompt.toLowerCase(Locale.ROOT).contains("greet"),
        (args, memoryKey) -> {
          // "name" is optional, so read it with a blank default rather than the strict
          // required-argument helpers other tools use — an absent/blank optional argument
          // is expected, not an error.
          final String name = args.path("name").asText(DEFAULT_GREETEE).strip();
          final JsonNodeFactory factory = JsonNodeFactory.instance;
          return factory
              .arrayNode()
              .add(factory.objectNode().put("type", "text").put("text", "Hello " + name + "!"));
        });
  }

  private ToolDefinition weatherTool() {
    return ToolDefinition.of(
        "get_weather_forecast",
        "Use this tool whenever the user asks about the weather, temperature, "
            + "forecast, or climate conditions for any location. "
            + "Returns current conditions plus a 3-day forecast including temperature, "
            + "weather description, humidity, and wind speed.",
        List.of(
            new ToolParameter(
                "location",
                "City name, address, or landmark to get the weather for. "
                    + "Examples: \"London\", \"New York\", \"Sydney, Australia\", \"Eiffel Tower\".")),
        prompt -> {
          String lower = prompt.toLowerCase(Locale.ROOT);
          return lower.contains("weather")
              || lower.contains("forecast")
              || lower.contains("temperature")
              || lower.contains("rain")
              || lower.contains("snow")
              || lower.contains("sunny")
              || lower.contains("cloudy")
              || lower.contains("humidity")
              || lower.contains("wind")
              || lower.contains("climate");
        },
        (args, memoryKey) -> {
          String location = args.path("location").asText("").strip();
          if (location.isEmpty()) {
            throw new IllegalArgumentException("'location' is required");
          }
          String summary = utils.fetchWeather(location);
          JsonNodeFactory factory = JsonNodeFactory.instance;
          return factory
              .arrayNode()
              .add(factory.objectNode().put("type", "text").put("text", summary));
        });
  }
}
