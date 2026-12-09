package com.ticketing.gateway.proxy;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;

@Configuration
@EnableConfigurationProperties(ProxyTimeoutProperties.class)
public class ProxyTimeoutConfig {

    /**
     * 게이트웨이의 프록시가 쓰는 요청 팩토리다. 스프링 게이트웨이는 이 타입의 빈이 있으면 그것으로 서비스를 호출한다.
     * 리다이렉트를 따라가지 않는 것은 게이트웨이의 기본 동작이다(OAuth2 로그인의 302를 브라우저에 그대로 넘겨야 한다).
     */
    @Bean
    public ClientHttpRequestFactory proxyRequestFactory(ProxyTimeoutProperties properties) {
        ClientHttpRequestFactoryBuilder<?> builder = ClientHttpRequestFactoryBuilder.detect();
        return new RouteTimeoutRequestFactory(properties, readTimeout -> builder.build(HttpClientSettings.defaults()
                .withConnectTimeout(properties.getConnectTimeout())
                .withReadTimeout(readTimeout)
                .withRedirects(HttpRedirects.DONT_FOLLOW)));
    }
}
