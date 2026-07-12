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
 * <p>Weather uses Open-Meteo (https://open-meteo.com) — free, no API key, ~100-300 ms responses.
 * Two calls: geocoding-api.open-meteo.com resolves the location to lat/lon, then api.open-meteo.com
 * returns current conditions and a 3-day daily forecast.
 */
@Component
public class ToolProvider implements McpToolProvider {

  /** Creates the provider; Spring populates {@code @Value} fields after construction. */
  public ToolProvider() {}

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  /** HTTP status code indicating a successful response. */
  private static final int HTTP_OK = 200;

  /** Initial capacity for the forecast {@link StringBuilder}, sized to a typical report. */
  private static final int REPORT_CAPACITY = 512;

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
                || prompt.toLowerCase(Locale.ROOT).contains("greet")
                || prompt.toLowerCase(Locale.ROOT).contains("hello_world"),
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
          String summary = fetchWeather(location);
          JsonNodeFactory factory = JsonNodeFactory.instance;
          return factory
              .arrayNode()
              .add(factory.objectNode().put("type", "text").put("text", summary));
        });
  }

  /**
   * Fetches current conditions and a 3-day forecast for {@code location} from Open-Meteo and
   * renders them as a markdown report.
   *
   * <p>Two HTTP calls are made: the geocoding API resolves {@code location} to a latitude/longitude
   * and timezone (only the part before the first comma is sent, since the geocoding API matches by
   * city name only), then the forecast API returns current conditions plus daily highs/lows for the
   * next three days, in the units selected by {@link #unitSystem}.
   *
   * @param location city name, address, or landmark to look up
   * @return a markdown-formatted weather report
   * @throws Exception if the location cannot be resolved, either HTTP call fails or returns a
   *     non-200 status, or the response cannot be parsed
   */
  public String fetchWeather(final String location) throws Exception {
    boolean usUnits = !"metric".equalsIgnoreCase(unitSystem);

    // Step 1: geocode the location name → lat/lon + timezone.
    // Strip everything after the first comma (e.g. ", NV" or ", California") since the
    // Open-Meteo geocoding API searches by city name only and returns no results for
    // "Las Vegas, NV" but finds "Las Vegas" fine.
    String cityName = location.contains(",") ? location.split(",")[0].strip() : location;
    String geoUrl =
        "https://geocoding-api.open-meteo.com/v1/search?name="
            + java.net.URLEncoder.encode(cityName, java.nio.charset.StandardCharsets.UTF_8)
            + "&count=1&language=en&format=json";
    JsonNode geoData = fetch(geoUrl);
    JsonNode results = geoData.path("results");
    if (!results.isArray() || results.isEmpty()) {
      throw new IllegalStateException("Location not found: " + location);
    }
    JsonNode place = results.get(0);
    double lat = place.path("latitude").asDouble();
    double lon = place.path("longitude").asDouble();
    String timezone = place.path("timezone").asText("auto");
    String resolvedName = place.path("name").asText(location);
    String country = place.path("country").asText("");

    // Step 2: fetch current conditions + 3-day daily forecast
    String tempUnit = usUnits ? "fahrenheit" : "celsius";
    String windUnit = usUnits ? "mph" : "kmh";
    String forecastUrl =
        "https://api.open-meteo.com/v1/forecast"
            + "?latitude="
            + lat
            + "&longitude="
            + lon
            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature"
            + ",weather_code,wind_speed_10m,wind_direction_10m,visibility"
            + "&daily=weather_code,temperature_2m_max,temperature_2m_min"
            + ",sunrise,sunset,precipitation_probability_max"
            + "&temperature_unit="
            + tempUnit
            + "&wind_speed_unit="
            + windUnit
            + "&precipitation_unit="
            + (usUnits ? "inch" : "mm")
            + "&timezone="
            + timezone.replace("/", "%2F")
            + "&forecast_days=3";
    JsonNode forecast = fetch(forecastUrl);

    return formatWeather(resolvedName, country, usUnits, forecast);
  }

  private JsonNode fetch(final String url) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder()
            .uri(URI.create(url))
            .header("User-Agent", "mcpsample-weather-tool/1.0")
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != HTTP_OK) {
      throw new IllegalStateException("HTTP " + response.statusCode() + " from: " + url);
    }
    return mapper.readTree(response.body());
  }

  private String formatWeather(
      final String name, final String country, final boolean usUnits, final JsonNode data) {
    StringBuilder b = new StringBuilder(REPORT_CAPACITY);
    String header = country.isEmpty() ? name : name + ", " + country;
    b.append("# Weather for ").append(header).append("\n\n");

    appendCurrent(b, data.path("current"), usUnits);
    appendForecast(b, data.path("daily"), usUnits);

    return b.toString().strip();
  }

  private void appendCurrent(final StringBuilder b, final JsonNode cur, final boolean usUnits) {
    if (cur.isMissingNode()) return;
    String tempUnit = usUnits ? "°F" : "°C";
    String windUnit = usUnits ? "mph" : "km/h";
    b.append("## Current Conditions\n")
        .append("- **Temperature:** ")
        .append(cur.path("temperature_2m").asText("?"))
        .append(tempUnit)
        .append('\n')
        .append("- **Feels like:** ")
        .append(cur.path("apparent_temperature").asText("?"))
        .append(tempUnit)
        .append('\n')
        .append("- **Description:** ")
        .append(wmoDescription(cur.path("weather_code").asInt(-1)))
        .append('\n')
        .append("- **Humidity:** ")
        .append(cur.path("relative_humidity_2m").asText("?"))
        .append("%\n")
        .append("- **Wind:** ")
        .append(Math.round(cur.path("wind_speed_10m").asDouble(0)))
        .append(' ')
        .append(windUnit)
        .append(" from ")
        .append(windDirection(cur.path("wind_direction_10m").asInt(0)))
        .append('\n')
        .append("- **Visibility:** ")
        .append(
            usUnits
                ? Math.round(cur.path("visibility").asDouble(0) / 5280.0) + " mi"
                : Math.round(cur.path("visibility").asDouble(0) / 1000.0) + " km")
        .append("\n\n");
  }

  private void appendForecast(final StringBuilder b, final JsonNode daily, final boolean usUnits) {
    if (daily.isMissingNode()) return;
    JsonNode dates = daily.path("time");
    JsonNode maxTemps = daily.path("temperature_2m_max");
    JsonNode minTemps = daily.path("temperature_2m_min");
    JsonNode codes = daily.path("weather_code");
    JsonNode sunrises = daily.path("sunrise");
    JsonNode sunsets = daily.path("sunset");
    JsonNode precip = daily.path("precipitation_probability_max");
    String tempUnit = usUnits ? "°F" : "°C";

    b.append("## 3-Day Forecast\n\n");
    for (int i = 0; i < dates.size(); i++) {
      b.append("**")
          .append(dates.get(i).asText())
          .append("**\n")
          .append("- High: ")
          .append(maxTemps.get(i).asText("?"))
          .append(tempUnit)
          .append(" / Low: ")
          .append(minTemps.get(i).asText("?"))
          .append(tempUnit)
          .append('\n')
          .append("- ")
          .append(wmoDescription(codes.get(i).asInt(-1)))
          .append('\n')
          .append("- Precip chance: ")
          .append(precip.get(i).asText("0"))
          .append("%\n")
          .append("- Sunrise: ")
          .append(sunrises.get(i).asText("?"))
          .append(" / Sunset: ")
          .append(sunsets.get(i).asText("?"))
          .append("\n\n");
    }
  }

  private static String wmoDescription(final int code) {
    return switch (code) {
      case 0 -> "Clear sky";
      case 1 -> "Mainly clear";
      case 2 -> "Partly cloudy";
      case 3 -> "Overcast";
      case 45, 48 -> "Fog";
      case 51 -> "Light drizzle";
      case 53 -> "Moderate drizzle";
      case 55 -> "Dense drizzle";
      case 61 -> "Slight rain";
      case 63 -> "Moderate rain";
      case 65 -> "Heavy rain";
      case 71 -> "Slight snow";
      case 73 -> "Moderate snow";
      case 75 -> "Heavy snow";
      case 77 -> "Snow grains";
      case 80 -> "Slight showers";
      case 81 -> "Moderate showers";
      case 82 -> "Violent showers";
      case 85, 86 -> "Snow showers";
      case 95 -> "Thunderstorm";
      case 96, 99 -> "Thunderstorm with hail";
      default -> "Unknown";
    };
  }

  private static String windDirection(final int degrees) {
    String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    return dirs[(int) Math.round(degrees / 45.0) % 8];
  }
}
