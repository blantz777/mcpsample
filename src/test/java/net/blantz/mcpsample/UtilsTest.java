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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UtilsTest {

  private static WireMockServer wm;

  private static final String GEO_OK =
      """
      {"results":[{"name":"Las Vegas","country":"United States","latitude":36.17,
        "longitude":-115.14,"timezone":"America/Los_Angeles"}]}
      """;

  /** Codes covering every wmoDescription branch, including an unknown code (42). */
  private static final int[] CODES = {
    0, 1, 2, 3, 45, 48, 51, 53, 55, 61, 63, 65, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99, 42
  };

  @BeforeAll
  static void start() {
    // Bind to loopback only: on macOS a 0.0.0.0 bind can "succeed" on a port another process holds
    // on 127.0.0.1, and the test then talks to that process (see Ai-router TestNet).
    wm = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    wm.start();
  }

  @AfterAll
  static void stop() {
    wm.stop();
  }

  @BeforeEach
  void reset() {
    wm.resetAll();
  }

  private Utils utils(final String units) {
    return new Utils(units, wm.baseUrl(), wm.baseUrl());
  }

  private static String forecastJson() {
    StringBuilder time = new StringBuilder();
    StringBuilder nums = new StringBuilder();
    StringBuilder codes = new StringBuilder();
    StringBuilder sun = new StringBuilder();
    for (int i = 0; i < CODES.length; i++) {
      String sep = i == 0 ? "" : ",";
      time.append(sep).append("\"2026-11-").append(String.format("%02d", i + 1)).append('"');
      nums.append(sep).append(i);
      codes.append(sep).append(CODES[i]);
      sun.append(sep).append("\"06:").append(String.format("%02d", i)).append('"');
    }
    return """
        {"current":{"temperature_2m":71.2,"apparent_temperature":70.1,"weather_code":2,
          "relative_humidity_2m":20,"wind_speed_10m":5.6,"wind_direction_10m":90,
          "visibility":52800},
         "daily":{"time":[%s],"temperature_2m_max":[%s],"temperature_2m_min":[%s],
          "weather_code":[%s],"sunrise":[%s],"sunset":[%s],
          "precipitation_probability_max":[%s]}}
        """
        .formatted(time, nums, nums, codes, sun, sun, nums);
  }

  @Test
  void usUnitsReportStripsQualifierAndCoversAllCodes() throws Exception {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson(GEO_OK)));
    wm.stubFor(get(urlPathEqualTo("/v1/forecast")).willReturn(okJson(forecastJson())));

    String report = utils("us").fetchWeather("Las Vegas, NV");

    assertThat(report)
        .startsWith("# Weather for Las Vegas, United States")
        .contains("**Temperature:** 71.2°F")
        .contains("**Feels like:** 70.1°F")
        .contains("**Description:** Partly cloudy")
        .contains("**Humidity:** 20%")
        .contains("**Wind:** 6 mph from E")
        .contains("**Visibility:** 10 mi")
        .contains("## 3-Day Forecast")
        .contains("**2026-11-01**")
        .contains("- High: 0°F / Low: 0°F")
        .contains("- Precip chance: 0%")
        .contains("- Sunrise: 06:00 / Sunset: 06:00");
    for (String d :
        new String[] {
          "Clear sky",
          "Mainly clear",
          "Overcast",
          "Fog",
          "Light drizzle",
          "Moderate drizzle",
          "Dense drizzle",
          "Slight rain",
          "Moderate rain",
          "Heavy rain",
          "Slight snow",
          "Moderate snow",
          "Heavy snow",
          "Snow grains",
          "Slight showers",
          "Moderate showers",
          "Violent showers",
          "Snow showers",
          "Thunderstorm",
          "Thunderstorm with hail",
          "Unknown"
        }) {
      assertThat(report).contains("- " + d + "\n");
    }

    wm.verify(
        getRequestedFor(urlPathEqualTo("/v1/search"))
            .withQueryParam("name", equalTo("Las Vegas"))
            .withHeader("User-Agent", equalTo("mcpsample-weather-tool/1.0")));
    wm.verify(
        getRequestedFor(urlPathEqualTo("/v1/forecast"))
            .withQueryParam("temperature_unit", equalTo("fahrenheit"))
            .withQueryParam("wind_speed_unit", equalTo("mph"))
            .withQueryParam("precipitation_unit", equalTo("inch"))
            .withQueryParam("timezone", equalTo("America/Los_Angeles"))
            .withQueryParam("forecast_days", equalTo("3")));
  }

  @Test
  void metricUnitsAndMissingFieldsUseDefaults() throws Exception {
    wm.stubFor(
        get(urlPathEqualTo("/v1/search"))
            .willReturn(okJson("{\"results\":[{\"latitude\":1.5,\"longitude\":2.5}]}")));
    wm.stubFor(
        get(urlPathEqualTo("/v1/forecast"))
            .willReturn(okJson("{\"current\":{\"visibility\":24000},\"daily\":{}}")));

    String report = utils("METRIC").fetchWeather("Nowhere");

    assertThat(report)
        .startsWith("# Weather for Nowhere\n")
        .contains("**Temperature:** ?°C")
        .contains("**Description:** Unknown")
        .contains("**Wind:** 0 km/h from N")
        .contains("**Visibility:** 24 km")
        .endsWith("## 3-Day Forecast");
    wm.verify(
        getRequestedFor(urlPathEqualTo("/v1/forecast"))
            .withQueryParam("latitude", equalTo("1.5"))
            .withQueryParam("longitude", equalTo("2.5"))
            .withQueryParam("temperature_unit", equalTo("celsius"))
            .withQueryParam("wind_speed_unit", equalTo("kmh"))
            .withQueryParam("precipitation_unit", equalTo("mm"))
            .withQueryParam("timezone", equalTo("auto")));
  }

  @Test
  void shortDailyArraysNegativeWindAndLeadingCommaDoNotFail() throws Exception {
    wm.stubFor(
        get(urlPathEqualTo("/v1/search"))
            .willReturn(
                okJson(
                    "{\"results\":[{\"latitude\":1,\"longitude\":2,"
                        + "\"timezone\":\"America/Los_Angeles\"}]}")));
    wm.stubFor(
        get(urlPathEqualTo("/v1/forecast"))
            .willReturn(
                okJson(
                    "{\"current\":{\"wind_direction_10m\":-90},"
                        + "\"daily\":{\"time\":[\"2026-11-01\",\"2026-11-02\"],"
                        + "\"temperature_2m_max\":[60]}}")));

    String report = utils("us").fetchWeather(" ,NV");

    assertThat(report)
        .contains("from W")
        .contains("**2026-11-02**\n- High: ?°F / Low: ?°F")
        .contains("- Sunrise: ? / Sunset: ?");
    wm.verify(getRequestedFor(urlPathEqualTo("/v1/search")).withQueryParam("name", equalTo("NV")));
    wm.verify(
        getRequestedFor(urlPathEqualTo("/v1/forecast"))
            .withQueryParam("timezone", equalTo("America/Los_Angeles")));
  }

  @Test
  void blankLocationIsLookedUpAsIs() throws Exception {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson("{\"results\":[]}")));

    assertThatThrownBy(() -> utils("us").fetchWeather(" , ")).hasMessage("Location not found:  , ");
  }

  @Test
  void nullUnitsDefaultToUsAndEmptyForecastHasOnlyHeader() throws Exception {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson(GEO_OK)));
    wm.stubFor(get(urlPathEqualTo("/v1/forecast")).willReturn(okJson("{}")));

    assertThat(utils(null).fetchWeather("Las Vegas"))
        .isEqualTo("# Weather for Las Vegas, United States");
  }

  @Test
  void publicConstructorBuildsInstance() {
    assertThat(new Utils("us")).isNotNull();
  }

  @Test
  void emptyResultsThrowLocationNotFound() {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson("{\"results\":[]}")));
    assertThatThrownBy(() -> utils("us").fetchWeather("Atlantis"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Location not found: Atlantis");
  }

  @Test
  void missingResultsThrowLocationNotFound() {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson("{}")));
    assertThatThrownBy(() -> utils("us").fetchWeather("Atlantis"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Location not found: Atlantis");
  }

  @Test
  void non200StatusThrows() {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(aResponse().withStatus(503)));
    assertThatThrownBy(() -> utils("us").fetchWeather("Paris"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("HTTP 503 from: " + wm.baseUrl() + "/v1/search?name=Paris");
  }

  @Test
  void resultsThatAreNotAnArrayThrowLocationNotFound() {
    wm.stubFor(
        get(urlPathEqualTo("/v1/search"))
            .willReturn(okJson("{\"results\":{\"latitude\":1,\"longitude\":2}}")));
    assertThatThrownBy(() -> utils("us").fetchWeather("Atlantis"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Location not found: Atlantis");
  }

  @Test
  void metricForecastLinesUseCelsius() throws Exception {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson(GEO_OK)));
    wm.stubFor(
        get(urlPathEqualTo("/v1/forecast"))
            .willReturn(
                okJson(
                    "{\"current\":{\"wind_direction_10m\":100},"
                        + "\"daily\":{\"time\":[\"2026-11-01\"],"
                        + "\"temperature_2m_max\":[21],\"temperature_2m_min\":[9]}}")));

    assertThat(utils("metric").fetchWeather("Las Vegas"))
        .contains("- High: 21°C / Low: 9°C")
        .contains("from E");
  }

  @Test
  void windDirectionRoundsToTheNearestCompassPoint() throws Exception {
    wm.stubFor(get(urlPathEqualTo("/v1/search")).willReturn(okJson(GEO_OK)));
    wm.stubFor(
        get(urlPathEqualTo("/v1/forecast"))
            .willReturn(okJson("{\"current\":{\"wind_direction_10m\":350}}")));

    assertThat(utils("us").fetchWeather("Las Vegas")).contains("from N");
  }
}
