package com.lantz.mcpsample;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lantz.mcpserver.config.McpToolProvider;
import com.lantz.mcpserver.pojo.ToolDefinition;
import com.lantz.mcpserver.pojo.ToolParameter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * MCP tool provider exposing the weather forecast and hello world tools.
 *
 * <p>Weather uses wttr.in (https://wttr.in) — free, no API key required. Example:
 * https://wttr.in/London?format=j1
 */
@Component
public class ToolProvider implements McpToolProvider {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  /** {@code true} for US units (°F, mph, miles); {@code false} for metric (°C, km/h, km). */
  @org.springframework.beans.factory.annotation.Value("${weather.units:us}")
  private String unitSystem;

  /** When {@code false} (default), the hello_world tool is not registered. */
  @org.springframework.beans.factory.annotation.Value("${tools.hello-world.enabled:false}")
  private boolean helloWorldEnabled;

  private final ObjectMapper mapper = new ObjectMapper();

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

  private ToolDefinition helloWorldTool() {
    return ToolDefinition.of(
        "hello_world",
        "Use this tool when the user wants to say hello or greet someone by name.",
        List.of(new ToolParameter("name", "The name to greet.")),
        prompt ->
            prompt.toLowerCase().contains("hello")
                || prompt.toLowerCase().contains("greet")
                || prompt.toLowerCase().contains("hello_world"),
        (args, memoryKey) -> {
          final String name = args.path("name").asText();
          final JsonNodeFactory f = JsonNodeFactory.instance;
          return f.arrayNode()
              .add(f.objectNode().put("type", "text").put("text", "Hello " + name + "!"));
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
          String lower = prompt.toLowerCase();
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
        (args, memoryKey) -> fetchWeather(args),
        true);
  }

  private ArrayNode fetchWeather(JsonNode arguments) throws Exception {
    String location = arguments.path("location").asText("").strip();
    if (location.isEmpty()) {
      throw new IllegalArgumentException("'location' is required");
    }

    String url = "https://wttr.in/" + location.replace(" ", "+") + "?format=j1";

    HttpRequest request =
        HttpRequest.newBuilder()
            .uri(URI.create(url))
            .header("User-Agent", "mcpsample-weather-tool/1.0")
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build();

    HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());

    if (response.statusCode() != 200) {
      throw new IllegalStateException(
          "Weather service returned HTTP " + response.statusCode() + " for location: " + location);
    }

    JsonNode data = mapper.readTree(response.body());
    String summary = formatWeather(location, data);

    JsonNodeFactory f = JsonNodeFactory.instance;
    return f.arrayNode().add(f.objectNode().put("type", "text").put("text", summary));
  }

  private String formatWeather(String location, JsonNode data) {
    boolean us = "us".equalsIgnoreCase(unitSystem);
    StringBuilder sb = new StringBuilder();
    sb.append("# Weather for ").append(location).append("\n\n");

    // Current conditions
    JsonNode current = data.path("current_condition").get(0);
    if (current != null) {
      sb.append("## Current Conditions\n");
      if (us) {
        sb.append("- **Temperature:** ")
            .append(current.path("temp_F").asText("?"))
            .append("°F")
            .append(" (")
            .append(current.path("temp_C").asText("?"))
            .append("°C)\n");
        sb.append("- **Feels like:** ")
            .append(
                current
                    .path(
                        "FeelsLasText(\"?\")).append(\" km/h \")\n"
                            + "                  .append(current.path(\"winddir16Point\")ikeF")
                    .asText("?"))
            .append("°F\n");
      } else {
        sb.append("- **Temperature:** ")
            .append(current.path("temp_C").asText("?"))
            .append("°C")
            .append(" (")
            .append(current.path("temp_F").asText("?"))
            .append("°F)\n");
        sb.append("- **Feels like:** ")
            .append(current.path("FeelsLikeC").asText("?"))
            .append("°C\n");
      }
      sb.append("- **Description:** ").append(descriptionOf(current)).append("\n");
      sb.append("- **Humidity:** ").append(current.path("humidity").asText("?")).append("%\n");
      if (us) {
        sb.append("- **Wind:** ")
            .append(current.path("windspeedMiles").asText("?"))
            .append(" mph ")
            .append(current.path("winddir16Point").asText(""))
            .append("\n");
        sb.append("- **Visibility:** ")
            .append(current.path("visibilityMiles").asText("?"))
            .append(" mi\n\n");
      } else {
        sb.append("- **Wind:** ").append(current.path("windspeedKmph").asText("")).append("\n");
        sb.append("- **Visibility:** ")
            .append(current.path("visibility").asText("?"))
            .append(" km\n\n");
      }
    }

    // 3-day forecast
    JsonNode weather = data.path("weather");
    if (weather.isArray() && !weather.isEmpty()) {
      sb.append("## 3-Day Forecast\n\n");
      for (JsonNode day : weather) {
        sb.append("**").append(day.path("date").asText("?")).append("**\n");
        if (us) {
          sb.append("- High: ")
              .append(day.path("maxtempF").asText("?"))
              .append("°F")
              .append(" / Low: ")
              .append(day.path("mintempF").asText("?"))
              .append("°F\n");
        } else {
          sb.append("- High: ")
              .append(day.path("maxtempC").asText("?"))
              .append("°C")
              .append(" / Low: ")
              .append(day.path("mintempC").asText("?"))
              .append("°C\n");
        }
        sb.append("- Sunrise: ")
            .append(day.path("astronomy").get(0).path("sunrise").asText("?"))
            .append("\n");
        sb.append("- Sunset: ")
            .append(day.path("astronomy").get(0).path("sunset").asText("?"))
            .append("\n");

        // Hourly summary (pick noon)
        JsonNode hourly = day.path("hourly");
        if (hourly.isArray()) {
          for (JsonNode h : hourly) {
            if ("1200".equals(h.path("time").asText(""))) {
              String midTemp =
                  us ? h.path("tempF").asText("?") + "°F" : h.path("tempC").asText("?") + "°C";
              sb.append("- Midday: ")
                  .append(descriptionOf(h))
                  .append(", ")
                  .append(midTemp)
                  .append(", ")
                  .append(h.path("chanceofrain").asText("0"))
                  .append("% rain chance\n");
            }
          }
        }
        sb.append("\n");
      }
    }

    // Nearest area
    JsonNode nearest = data.path("nearest_area");
    if (nearest.isArray() && !nearest.isEmpty()) {
      JsonNode area = nearest.get(0);
      String city = textOf(area.path("areaName"));
      String country = textOf(area.path("country"));
      if (!city.isEmpty() || !country.isEmpty()) {
        sb.append("*Showing weather for: ").append(city);
        if (!country.isEmpty()) sb.append(", ").append(country);
        sb.append("*\n");
      }
    }

    return sb.toString().strip();
  }

  private String descriptionOf(JsonNode node) {
    JsonNode desc = node.path("weatherDesc");
    if (desc.isArray() && !desc.isEmpty()) return desc.get(0).path("value").asText("");
    return node.path("weatherDesc").asText("Unknown");
  }

  private String textOf(JsonNode node) {
    if (node.isArray() && !node.isEmpty()) return node.get(0).path("value").asText("");
    return node.asText("");
  }
}
