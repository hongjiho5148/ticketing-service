package com.ticketing.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.PropertySource;

/**
 * 실제 application.yml의 값이 의도대로인지 검사한다. 값이 코드에만 있으면 yml을 예전 값으로 되돌려도 다른 테스트가 모두 통과한다
 * (Redis 시간 제한에서 겪었다). 그래서 yml을 직접 읽는다.
 */
class ProxyTimeoutConfigTest {

    private static RouteTimeoutRequestFactory factoryFromYaml() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        MutablePropertySources mutable = new MutablePropertySources();
        sources.forEach(mutable::addLast);
        ProxyTimeoutProperties properties = new Binder(ConfigurationPropertySources.from(mutable))
                .bind("proxy-timeout", ProxyTimeoutProperties.class)
                .get();
        return new RouteTimeoutRequestFactory(properties, t -> null);
    }

    @Test
    void 서비스가_얼어도_가벼운_조회는_5초에_포기한다() throws Exception {
        RouteTimeoutRequestFactory factory = factoryFromYaml();

        assertThat(factory.readTimeoutFor("GET", "/api/events/277")).isEqualTo(Duration.ofSeconds(5));
        assertThat(factory.readTimeoutFor("GET", "/api/queue/status")).isEqualTo(Duration.ofSeconds(5));
        assertThat(factory.readTimeoutFor("GET", "/api/reservations/mine")).isEqualTo(Duration.ofSeconds(5));
        assertThat(factory.readTimeoutFor("GET", "/api/wishlist")).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void 쓰기는_서비스_안의_두_단계가_끝날_시간을_준다() throws Exception {
        RouteTimeoutRequestFactory factory = factoryFromYaml();

        assertThat(factory.readTimeoutFor("POST", "/api/reservations")).isEqualTo(Duration.ofSeconds(10));
        assertThat(factory.readTimeoutFor("DELETE", "/api/reservations/9")).isEqualTo(Duration.ofSeconds(10));
        assertThat(factory.readTimeoutFor("POST", "/api/queue/enter")).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void 관리자_가져오기와_결제_로그인은_외부_서비스를_부르므로_30초를_유지한다() throws Exception {
        RouteTimeoutRequestFactory factory = factoryFromYaml();

        assertThat(factory.readTimeoutFor("POST", "/api/events/admin/import/kopis")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("POST", "/api/orders/1/pay")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("POST", "/api/orders/1/cancel")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("POST", "/api/auth/login")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("GET", "/oauth2/authorization/google")).isEqualTo(Duration.ofSeconds(30));
        assertThat(factory.readTimeoutFor("POST", "/api/admin/coupons")).isEqualTo(Duration.ofSeconds(30));
    }
}
