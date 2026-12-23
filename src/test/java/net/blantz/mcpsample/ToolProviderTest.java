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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import net.blantz.mcp.api.ToolDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class ToolProviderTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private final Utils utils = mock(Utils.class);
  private final ToolProvider provider = new ToolProvider(utils);

  private ToolDefinition tool(final String name) {
    ReflectionTestUtils.setField(provider, "helloWorldEnabled", true);
    return provider.toolDefinitions().stream()
        .filter(t -> t.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void serverIdentity() {
    assertThat(provider.mcpServerName()).isEqualTo("weather-service");
    assertThat(provider.mcpServerVersion()).isEqualTo("1.0.0");
  }

  @Test
  void helloWorldDisabledByDefault() {
    List<ToolDefinition> tools = new ToolProvider("metric").toolDefinitions();
    assertThat(tools).extracting(ToolDefinition::name).containsExactly("get_weather_forecast");
  }

  @Test
  void helloWorldRegisteredWhenEnabled() {
    ReflectionTestUtils.setField(provider, "helloWorldEnabled", true);
    assertThat(provider.toolDefinitions())
        .extracting(ToolDefinition::name)
        .containsExactly("get_weather_forecast", "hello_world");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "What's the WEATHER",
        "forecast?",
        "temperature",
        "rain",
        "snow",
        "sunny",
        "cloudy",
        "humidity",
        "wind",
        "climate"
      })
  void weatherMatcherKeywords(final String prompt) {
    assertThat(tool("get_weather_forecast").hasTool(prompt)).isTrue();
  }

  @Test
  void weatherMatcherRejectsOther() {
    assertThat(tool("get_weather_forecast").hasTool("tell me a joke")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"Hello there", "please GREET bob", "call hello_world"})
  void helloMatcherKeywords(final String prompt) {
    assertThat(tool("hello_world").hasTool(prompt)).isTrue();
  }

  @Test
  void helloMatcherRejectsOther() {
    assertThat(tool("hello_world").hasTool("weather in Paris")).isFalse();
  }

  @Test
  void helloGreetsByName() throws Exception {
    JsonNode out = tool("hello_world").executeTool(mapper.readTree("{\"name\":\" Bob \"}"), "k");
    assertThat(out.get(0).path("type").asText()).isEqualTo("text");
    assertThat(out.get(0).path("text").asText()).isEqualTo("Hello Bob!");
  }

  @Test
  void helloDefaultsToStranger() throws Exception {
    JsonNode out = tool("hello_world").executeTool(mapper.createObjectNode(), "k");
    assertThat(out.get(0).path("text").asText()).isEqualTo("Hello Stranger!");
  }

  @Test
  void weatherDelegatesToUtils() throws Exception {
    when(utils.fetchWeather("Paris")).thenReturn("# Weather for Paris");
    JsonNode out =
        tool("get_weather_forecast")
            .executeTool(mapper.readTree("{\"location\":\"  Paris \"}"), "k");
    assertThat(out.get(0).path("type").asText()).isEqualTo("text");
    assertThat(out.get(0).path("text").asText()).isEqualTo("# Weather for Paris");
  }

  @Test
  void weatherRequiresLocation() {
    ToolDefinition weather = tool("get_weather_forecast");
    assertThatThrownBy(() -> weather.executeTool(mapper.readTree("{\"location\":\"  \"}"), "k"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("'location' is required");
    assertThatThrownBy(() -> weather.executeTool(mapper.createObjectNode(), "k"))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(utils);
  }
}
