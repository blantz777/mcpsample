package com.lantz.mcpsample;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Locale;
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

  /** HTTP status code indicating a successful response. */
  private static final int HTTP_OK = 200;

  /** Initial capacity for the forecast {@link StringBuilder}, sized to a typical report. */
  private static final int REPORT_CAPACITY = 512;

  /** The hourly entry time, in {@code HHmm} form, used as the midday summary. */
  private static final String MIDDAY_TIME = "1200";

  /**
   * Unit system for the weather report. Anything other than {@code "metric"} (the default) yields
   * US units (°F, mph, miles); {@code "metric"} yields °C, km/h, km. Temperature and "feels like"
   * therefore default to Fahrenheit.
   */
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
            prompt.toLowerCase(Locale.ROOT).contains("hello")
                || prompt.toLowerCase(Locale.ROOT).contains("greet")
                || prompt.toLowerCase(Locale.ROOT).contains("hello_world"),
        (args, memoryKey) -> {
          final String name = args.path("name").asText();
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
          String summary = fetchWeather(location);
          JsonNodeFactory factory = JsonNodeFactory.instance;
          return factory
              .arrayNode()
              .add(factory.objectNode().put("type", "text").put("text", summary));
        });
  }

  public String fetchWeather(final String location) throws Exception {
    String url = "https://wttr.in/" + location.replace(" ", "+") + "?format=j1";

    HttpRequest request =
        HttpRequest.newBuilder()
            .uri(URI.create(url))
            .header("User-Agent", "mcpsample-weather-tool/1.0")
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build();

    HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());

    if (response.statusCode() != HTTP_OK) {
      throw new IllegalStateException(
          "Weather service returned HTTP " + response.statusCode() + " for location: " + location);
    }

    JsonNode data = mapper.readTree(response.body());
    return formatWeather(location, data);
  }

  private String formatWeather(final String location, final JsonNode data) {
    // Fahrenheit is the default; only an explicit "metric" setting switches to Celsius.
    boolean usUnits = !"metric".equalsIgnoreCase(unitSystem);
    StringBuilder builder = new StringBuilder(REPORT_CAPACITY);
    builder.append("# Weather for ").append(location).append("\n\n");

    appendCurrentConditions(builder, data, usUnits);
    appendForecast(builder, data, usUnits);
    appendNearestArea(builder, data);

    return builder.toString().strip();
  }

  private void appendCurrentConditions(
      final StringBuilder builder, final JsonNode data, final boolean usUnits) {
    JsonNode current = data.path("current_condition").get(0);
    if (current == null) {
      return;
    }
    builder.append("## Current Conditions\n");
    if (usUnits) {
      builder
          .append("- **Temperature:** ")
          .append(current.path("temp_F").asText("?"))
          .append("°F (")
          .append(current.path("temp_C").asText("?"))
          .append("°C)\n- **Feels like:** ")
          .append(current.path("FeelsLikeF").asText("?"))
          .append("°F\n");
    } else {
      builder
          .append("- **Temperature:** ")
          .append(current.path("temp_C").asText("?"))
          .append("°C (")
          .append(current.path("temp_F").asText("?"))
          .append("°F)\n- **Feels like:** ")
          .append(current.path("FeelsLikeC").asText("?"))
          .append("°C\n");
    }
    builder
        .append("- **Description:** ")
        .append(descriptionOf(current))
        .append("\n- **Humidity:** ")
        .append(current.path("humidity").asText("?"))
        .append("%\n");
    if (usUnits) {
      builder
          .append("- **Wind:** ")
          .append(current.path("windspeedMiles").asText("?"))
          .append(" mph ")
          .append(current.path("winddir16Point").asText(""))
          .append("\n- **Visibility:** ")
          .append(current.path("visibilityMiles").asText("?"))
          .append(" mi\n\n");
    } else {
      builder
          .append("- **Wind:** ")
          .append(current.path("windspeedKmph").asText(""))
          .append("\n- **Visibility:** ")
          .append(current.path("visibility").asText("?"))
          .append(" km\n\n");
    }
  }

  private void appendForecast(
      final StringBuilder builder, final JsonNode data, final boolean usUnits) {
    JsonNode weather = data.path("weather");
    if (!weather.isArray() || weather.isEmpty()) {
      return;
    }
    builder.append("## 3-Day Forecast\n\n");
    for (JsonNode day : weather) {
      appendForecastDay(builder, day, usUnits);
    }
  }

  private void appendForecastDay(
      final StringBuilder builder, final JsonNode day, final boolean usUnits) {
    builder.append("**").append(day.path("date").asText("?")).append("**\n");
    if (usUnits) {
      builder
          .append("- High: ")
          .append(day.path("maxtempF").asText("?"))
          .append("°F / Low: ")
          .append(day.path("mintempF").asText("?"))
          .append("°F\n");
    } else {
      builder
          .append("- High: ")
          .append(day.path("maxtempC").asText("?"))
          .append("°C / Low: ")
          .append(day.path("mintempC").asText("?"))
          .append("°C\n");
    }
    builder
        .append("- Sunrise: ")
        .append(day.path("astronomy").get(0).path("sunrise").asText("?"))
        .append("\n- Sunset: ")
        .append(day.path("astronomy").get(0).path("sunset").asText("?"))
        .append('\n');

    appendMidday(builder, day, usUnits);
    builder.append('\n');
  }

  private void appendMidday(
      final StringBuilder builder, final JsonNode day, final boolean usUnits) {
    JsonNode hourly = day.path("hourly");
    if (!hourly.isArray()) {
      return;
    }
    for (JsonNode hour : hourly) {
      if (MIDDAY_TIME.equals(hour.path("time").asText(""))) {
        String midTemp =
            usUnits ? hour.path("tempF").asText("?") + "°F" : hour.path("tempC").asText("?") + "°C";
        builder
            .append("- Midday: ")
            .append(descriptionOf(hour))
            .append(", ")
            .append(midTemp)
            .append(", ")
            .append(hour.path("chanceofrain").asText("0"))
            .append("% rain chance\n");
      }
    }
  }

  private void appendNearestArea(final StringBuilder builder, final JsonNode data) {
    JsonNode nearest = data.path("nearest_area");
    if (!nearest.isArray() || nearest.isEmpty()) {
      return;
    }
    JsonNode area = nearest.get(0);
    String city = textOf(area.path("areaName"));
    String country = textOf(area.path("country"));
    if (!city.isEmpty() || !country.isEmpty()) {
      builder.append("*Showing weather for: ").append(city);
      if (!country.isEmpty()) builder.append(", ").append(country);
      builder.append("*\n");
    }
  }

  private String descriptionOf(final JsonNode node) {
    JsonNode desc = node.path("weatherDesc");
    String description;
    if (desc.isArray() && !desc.isEmpty()) {
      description = desc.get(0).path("value").asText("");
    } else {
      description = node.path("weatherDesc").asText("Unknown");
    }
    return description;
  }

  private String textOf(final JsonNode node) {
    String text;
    if (node.isArray() && !node.isEmpty()) {
      text = node.get(0).path("value").asText("");
    } else {
      text = node.asText("");
    }
    return text;
  }
}
