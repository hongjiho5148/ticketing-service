package com.ticketing.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.mock.http.client.MockClientHttpRequest;

/**
 * 경로와 메서드에 따라 응답 대기 시간이 다르게 적용되는지 검사한다. 서비스 없이 도는 테스트다.
 *
 * <p>event-service를 30초 얼린 시험에서 모든 경로가 30초씩 기다려, 공연 상세가 시험의 20초 제한까지 매달렸다.
 */
class RouteTimeoutRequestFactoryTest {

    private static ProxyTimeoutProperties properties() {
        ProxyTimeoutProperties properties = new ProxyTimeoutProperties();
        properties.setDefaultReadTimeout(Duration.ofSeconds(30));
        properties.setRules(List.of(
                rule(List.of(), "/api/events/admin/**", 30),
                rule(List.of("GET", "HEAD"), "/api/events/**", 5),
                rule(List.of(), "/api/events/**", 10)));
        return properties;
    }

    private static ProxyTimeoutProperties.Rule rule(List<String> methods, String path, int seconds) {
        ProxyTimeoutProperties.Rule rule = new ProxyTimeoutProperties.Rule();
        rule.setMethods(methods);
        rule.setPaths(List.of(path));
        rule.setReadTimeout(Duration.ofSeconds(seconds));
        return rule;
    }

    @Test
    void 조회는_짧게_쓰기는_그보다_길게_기다린다() {
        RouteTimeoutRequestFactory factory = new RouteTimeoutRequestFactory(properties(), t -> null);

        assertThat(factory.readTimeoutFor("GET", "/api/events/277")).isEqualTo(Duration.ofSeconds(5));
        assertThat(factory.readTimeoutFor("get", "/api/events/277/seats")).isEqualTo(Duration.ofSeconds(5));
        assertThat(factory.readTimeoutFor("POST", "/api/events/277/wishlist")).isEqualTo(Duration.ofSeconds(10));
        assertThat(factory.readTimeoutFor("DELETE", "/api/events/277")).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void 관리자_경로는_메서드와_상관없이_먼저_맞아서_오래_기다린다() {
        RouteTimeoutRequestFactory factory = new RouteTimeoutRequestFactory(properties(), t -> null);

        assertThat(factory.readTimeoutFor("POST", "/api/events/admin/import/kopis")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("GET", "/api/events/admin/stats")).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void 맞는_규칙이_없으면_기본값이다() {
        RouteTimeoutRequestFactory factory = new RouteTimeoutRequestFactory(properties(), t -> null);

        assertThat(factory.readTimeoutFor("POST", "/api/orders/1/pay")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("GET", "/api/auth/me")).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void 요청은_경로에_맞는_타임아웃으로_만든_팩토리로_가고_같은_값의_팩토리는_한_번만_만든다() throws IOException {
        List<Duration> built = new ArrayList<>();
        List<Duration> used = new ArrayList<>();
        RouteTimeoutRequestFactory factory = new RouteTimeoutRequestFactory(properties(), timeout -> {
            built.add(timeout);
            ClientHttpRequestFactory delegate = (uri, method) -> {
                used.add(timeout);
                return new MockClientHttpRequest(method, uri);
            };
            return delegate;
        });

        factory.createRequest(URI.create("http://event-service:8080/api/events/1"), HttpMethod.GET);
        factory.createRequest(URI.create("http://event-service:8080/api/events/2"), HttpMethod.GET);
        factory.createRequest(URI.create("http://event-service:8080/api/events/1/wishlist"), HttpMethod.POST);
        factory.createRequest(URI.create("http://event-service:8080/api/events/admin/import/kopis"), HttpMethod.POST);

        assertThat(used).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30));
        assertThat(built).containsExactlyInAnyOrder(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30));
    }
}
