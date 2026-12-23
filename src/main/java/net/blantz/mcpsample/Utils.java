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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Weather helper for the sample MCP server: geocodes a location name and fetches current conditions
 * plus a 3-day forecast from Open-Meteo, rendered as a markdown report.
 */
public class Utils {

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
  private final String unitSystem;

  private final ObjectMapper mapper = new ObjectMapper();

  /** Base URL of the Open-Meteo geocoding API (overridable in tests). */
  private final String geocodingBaseUrl;

  /** Base URL of the Open-Meteo forecast API (overridable in tests). */
  private final String forecastBaseUrl;

  /**
   * Creates the helper. {@code Utils} is not a Spring bean, so the caller supplies the unit system
   * (normally the {@code weather.units} property, injected into {@link ToolProvider}).
   *
   * @param unitSystem {@code "metric"} for metric units; anything else (including {@code null})
   *     yields US units
   */
  public Utils(final String unitSystem) {
    this(unitSystem, "https://geocoding-api.open-meteo.com", "https://api.open-meteo.com");
  }

  /**
   * Test seam: creates the helper against alternative API base URLs (e.g. a local WireMock).
   *
   * @param unitSystem see {@link #Utils(String)}
   * @param geocodingBaseUrl base URL of the geocoding API, without trailing slash
   * @param forecastBaseUrl base URL of the forecast API, without trailing slash
   */
  Utils(final String unitSystem, final String geocodingBaseUrl, final String forecastBaseUrl) {
    this.unitSystem = unitSystem;
    this.geocodingBaseUrl = geocodingBaseUrl;
    this.forecastBaseUrl = forecastBaseUrl;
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
    // The first non-blank part, so ",NV" looks up "NV" rather than an empty name.
    String cityName =
        java.util.Arrays.stream(location.split(","))
            .map(String::strip)
            .filter(part -> !part.isEmpty())
            .findFirst()
            .orElse(location.strip());
    String geoUrl =
        geocodingBaseUrl
            + "/v1/search?name="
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
        forecastBaseUrl
            + "/v1/forecast"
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
            + java.net.URLEncoder.encode(timezone, java.nio.charset.StandardCharsets.UTF_8)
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
    StringBuilder builder = new StringBuilder(REPORT_CAPACITY);
    String header = country.isEmpty() ? name : name + ", " + country;
    builder.append("# Weather for ").append(header).append("\n\n");

    appendCurrent(builder, data.path("current"), usUnits);
    appendForecast(builder, data.path("daily"), usUnits);

    return builder.toString().strip();
  }

  private void appendCurrent(
      final StringBuilder builder, final JsonNode cur, final boolean usUnits) {
    if (cur.isMissingNode()) return;
    String tempUnit = usUnits ? "°F" : "°C";
    String windUnit = usUnits ? "mph" : "km/h";
    builder
        .append("## Current Conditions\n- **Temperature:** ")
        .append(cur.path("temperature_2m").asText("?"))
        .append(tempUnit)
        .append("\n- **Feels like:** ")
        .append(cur.path("apparent_temperature").asText("?"))
        .append(tempUnit)
        .append("\n- **Description:** ")
        .append(wmoDescription(cur.path("weather_code").asInt(-1)))
        .append("\n- **Humidity:** ")
        .append(cur.path("relative_humidity_2m").asText("?"))
        .append("%\n- **Wind:** ")
        .append(Math.round(cur.path("wind_speed_10m").asDouble(0)))
        .append(' ')
        .append(windUnit)
        .append(" from ")
        .append(windDirection(cur.path("wind_direction_10m").asInt(0)))
        .append("\n- **Visibility:** ")
        .append(
            usUnits
                ? Math.round(cur.path("visibility").asDouble(0) / 5280.0) + " mi"
                : Math.round(cur.path("visibility").asDouble(0) / 1000.0) + " km")
        .append("\n\n");
  }

  private void appendForecast(
      final StringBuilder builder, final JsonNode daily, final boolean usUnits) {
    if (daily.isMissingNode()) return;
    JsonNode dates = daily.path("time");
    JsonNode maxTemps = daily.path("temperature_2m_max");
    JsonNode minTemps = daily.path("temperature_2m_min");
    JsonNode codes = daily.path("weather_code");
    JsonNode sunrises = daily.path("sunrise");
    JsonNode sunsets = daily.path("sunset");
    JsonNode precip = daily.path("precipitation_probability_max");
    String tempUnit = usUnits ? "°F" : "°C";

    builder.append("## 3-Day Forecast\n\n");
    // path(i), not get(i): a daily array shorter than "time" (or missing) reads as the "?"
    // default instead of throwing a NullPointerException.
    for (int i = 0; i < dates.size(); i++) {
      builder
          .append("**")
          .append(dates.path(i).asText())
          .append("**\n- High: ")
          .append(maxTemps.path(i).asText("?"))
          .append(tempUnit)
          .append(" / Low: ")
          .append(minTemps.path(i).asText("?"))
          .append(tempUnit)
          .append("\n- ")
          .append(wmoDescription(codes.path(i).asInt(-1)))
          .append("\n- Precip chance: ")
          .append(precip.path(i).asText("0"))
          .append("%\n- Sunrise: ")
          .append(sunrises.path(i).asText("?"))
          .append(" / Sunset: ")
          .append(sunsets.path(i).asText("?"))
          .append("\n\n");
    }
  }

  @SuppressWarnings("PMD.CyclomaticComplexity")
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
    // floorMod, not %: a negative heading would otherwise give a negative index.
    return dirs[Math.floorMod((int) Math.round(degrees / 45.0), 8)];
  }
}
