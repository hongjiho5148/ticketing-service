package com.ticketing.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

/** 프리플라이트 응답을 브라우저가 오래 기억해서, API 호출마다 OPTIONS 왕복이 끼지 않게 한다. */
class CorsConfigTest {

    private final CorsFilter filter = new CorsConfig().corsFilter("http://localhost:5173").getFilter();

    private MockHttpServletResponse preflight(String origin) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/api/orders/points");
        request.addHeader("Origin", origin);
        request.addHeader("Access-Control-Request-Method", "GET");
        request.addHeader("Access-Control-Request-Headers", "authorization");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> { };
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void allowedOriginsGetAOneHourPreflightCache() throws Exception {
        MockHttpServletResponse response = preflight("http://localhost:5173");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("http://localhost:5173");
        assertThat(response.getHeader("Access-Control-Max-Age")).isEqualTo("3600");
    }

    @Test
    void anOriginThatIsNotAllowedIsStillRejected() throws Exception {
        MockHttpServletResponse response = preflight("http://evil.example");

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
    }
}
