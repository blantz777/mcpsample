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

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiKeyAuthFilterTest {

  private final ApiKeyAuthFilter filter = new ApiKeyAuthFilter("secret", "X-API-Key");

  @Test
  void matchingKeyPassesThrough() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest("POST", "/mcp");
    req.addHeader("X-API-Key", "secret");
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(req, res, chain);

    assertThat(chain.getRequest()).isSameAs(req);
    assertThat(res.getStatus()).isEqualTo(200);
  }

  @Test
  void missingKeyIsRejected() throws Exception {
    assertRejected(new MockHttpServletRequest("POST", "/mcp"));
  }

  @Test
  void wrongKeyIsRejected() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest("POST", "/mcp");
    req.addHeader("X-API-Key", "nope");
    assertRejected(req);
  }

  private void assertRejected(final MockHttpServletRequest req) throws Exception {
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(req, res, chain);

    assertThat(chain.getRequest()).isNull();
    assertThat(res.getStatus()).isEqualTo(401);
    assertThat(res.getContentType()).isEqualTo("application/json;charset=UTF-8");
    assertThat(res.getContentAsString())
        .isEqualTo("{\"error\":\"unauthorized: missing or invalid X-API-Key header\"}");
  }
}
