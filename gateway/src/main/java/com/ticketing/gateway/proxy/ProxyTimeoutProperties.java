package com.ticketing.gateway.proxy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml의 proxy-timeout.* 설정이다. 게이트웨이가 프록시하는 서비스의 응답을 얼마나 기다리는지를 경로와 메서드별로 정한다.
 * 요청에 맞는 첫 규칙이 적용되고, 맞는 규칙이 없으면 defaultReadTimeout을 쓴다.
 */
@ConfigurationProperties(prefix = "proxy-timeout")
public class ProxyTimeoutProperties {

    private Duration connectTimeout = Duration.ofSeconds(2);
    private Duration defaultReadTimeout = Duration.ofSeconds(30);
    private List<Rule> rules = new ArrayList<>();

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getDefaultReadTimeout() {
        return defaultReadTimeout;
    }

    public void setDefaultReadTimeout(Duration defaultReadTimeout) {
        this.defaultReadTimeout = defaultReadTimeout;
    }

    public List<Rule> getRules() {
        return rules;
    }

    public void setRules(List<Rule> rules) {
        this.rules = rules;
    }

    public static class Rule {
        /** 비어 있으면 모든 메서드에 적용된다. */
        private List<String> methods = new ArrayList<>();
        private List<String> paths = new ArrayList<>();
        private Duration readTimeout = Duration.ofSeconds(30);

        public List<String> getMethods() {
            return methods;
        }

        public void setMethods(List<String> methods) {
            this.methods = methods;
        }

        public List<String> getPaths() {
            return paths;
        }

        public void setPaths(List<String> paths) {
            this.paths = paths;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }
    }
}
