package com.ticketing.gateway.proxy;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.util.AntPathMatcher;

/**
 * 게이트웨이가 서비스로 보내는 요청의 응답 대기 시간을 경로와 메서드별로 다르게 적용하는 요청 팩토리다.
 *
 * <p>예전에는 모든 경로가 30초였다. 30초는 관리자의 KOPIS 가져오기(최대 30개 공연) 때문에 잡은 값인데, 그 때문에 서비스가 얼면
 * 공연 상세 같은 가벼운 조회도 30초씩 매달렸다(event-service를 30초 얼린 시험에서 공연 상세 70건 중 50건이 시험의 20초 제한까지
 * 응답을 받지 못했고, 부하 생성기의 사용자들이 묶여 처리량이 평소의 약 2%로 떨어졌다). 서비스끼리의 호출은 읽기 5초로 이미 짧다.
 *
 * <p>조회(GET, HEAD)는 부작용이 없어서 일찍 포기해도 되므로 5초, 쓰기는 서비스 안의 연결 두 단계(서비스 간 호출 5초 + DB 대기)가
 * 끝날 시간을 주려고 10초로 둔다. 쓰기를 짧게 끊으면 서비스는 처리를 끝냈는데 사용자는 실패로 아는 경우가 늘어난다.
 */
public class RouteTimeoutRequestFactory implements ClientHttpRequestFactory {

    private final ProxyTimeoutProperties properties;
    private final Function<Duration, ClientHttpRequestFactory> factoryBuilder;
    private final Map<Duration, ClientHttpRequestFactory> factories = new ConcurrentHashMap<>();
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    /** @param factoryBuilder 읽기 타임아웃을 받아 그 값을 쓰는 요청 팩토리를 만든다. 같은 값은 한 번만 만든다. */
    public RouteTimeoutRequestFactory(ProxyTimeoutProperties properties, Function<Duration, ClientHttpRequestFactory> factoryBuilder) {
        this.properties = properties;
        this.factoryBuilder = factoryBuilder;
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) throws IOException {
        Duration timeout = readTimeoutFor(httpMethod.name(), uri.getPath());
        return factories.computeIfAbsent(timeout, factoryBuilder).createRequest(uri, httpMethod);
    }

    /** 요청에 맞는 첫 규칙의 읽기 타임아웃. 맞는 규칙이 없으면 기본값이다. */
    public Duration readTimeoutFor(String method, String path) {
        for (ProxyTimeoutProperties.Rule rule : properties.getRules()) {
            boolean methodMatches = rule.getMethods().isEmpty()
                    || rule.getMethods().stream().anyMatch(m -> m.equalsIgnoreCase(method));
            if (methodMatches && rule.getPaths().stream().anyMatch(p -> pathMatcher.match(p, path))) {
                return rule.getReadTimeout();
            }
        }
        return properties.getDefaultReadTimeout();
    }
}
