package com.lantz.mcpsample;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Starts the real Spring context (http profile) so wiring problems — such as Spring not finding the
 * constructor to use — fail the build instead of the deployed server.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("http")
class McpSampleApplicationTest {

  @Autowired private ToolProvider tools;

  @Test
  void contextStartsAndRegistersTheWeatherTool() {
    assertThat(tools.toolDefinitions())
        .anySatisfy(t -> assertThat(t.name()).isEqualTo("get_weather_forecast"));
  }
}
