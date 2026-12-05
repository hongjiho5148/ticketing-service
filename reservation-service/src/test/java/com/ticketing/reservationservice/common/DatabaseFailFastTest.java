package com.ticketing.reservationservice.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DB가 죽거나 얼었을 때 이 서비스가 빨리, 분명하게 실패하는지 검사한다. DB 없이 도는 테스트다.
 *
 * <p>장애 시험(MySQL을 30초 얼림)에서 요청이 5~20초 매달렸고 처리량이 평소의 약 1%로 떨어졌다. 원인은 DB 연결 대기 제한이
 * HikariCP 기본값(30초)이고 소켓 타임아웃이 없었던 것, 그리고 DB 오류가 처리되지 않아 500으로 나간 것이다.
 */
class DatabaseFailFastTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    /** 각 DB 오류가 실제로 나는 모양을 흉내 낸다. 어느 처리기가 고르는지는 Spring이 정한다(상속 관계 포함). */
    @RestController
    static class FailingController {
        @GetMapping("/pool-timeout")
        String poolTimeout() {
            throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                    new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 3000ms"));
        }

        @GetMapping("/jdbc-connection")
        String jdbcConnection() {
            throw new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection", new SQLException("Communications link failure"));
        }

        @GetMapping("/resource-failure")
        String resourceFailure() {
            throw new DataAccessResourceFailureException("could not execute statement; Communications link failure");
        }

        @GetMapping("/query-timeout")
        String queryTimeout() {
            throw new QueryTimeoutException("Query execution was interrupted");
        }

        @GetMapping("/commit-failure")
        String commitFailure() {
            // 장애 시험에서 실제로 난 오류: 커밋 순간 소켓 타임아웃
            throw new RecoverableDataAccessException("Hibernate transaction: Unable to commit against JDBC Connection",
                    new SQLException("Communications link failure"));
        }

        @GetMapping("/integrity")
        String integrity() {
            throw new DataIntegrityViolationException("Duplicate entry for key");
        }
    }

    private void assertAnnouncedAs503(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "3"))
                .andExpect(jsonPath("$.code").value("DB_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("잠시 후 다시 시도")))
                // 내부 정보가 사용자에게 새지 않는다
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Hikari"))))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("SQL"))));
    }

    @Test
    void aFullPoolThatTimesOutBecomesA503() throws Exception {
        assertAnnouncedAs503("/pool-timeout");
    }

    @Test
    void aFailureToGetAJdbcConnectionBecomesA503() throws Exception {
        assertAnnouncedAs503("/jdbc-connection");
    }

    @Test
    void aBrokenDatabaseLinkBecomesA503() throws Exception {
        assertAnnouncedAs503("/resource-failure");
    }

    @Test
    void aCommitThatTimesOutBecomesA503() throws Exception {
        assertAnnouncedAs503("/commit-failure");
    }

    @Test
    void aQueryTimeoutBecomesA503() throws Exception {
        assertAnnouncedAs503("/query-timeout");
    }

    @Test
    void aConstraintViolationIsStillAnswered_notAs503() throws Exception {
        // DB가 대답은 한 오류(제약 위반)를 "DB 장애"로 오해하지 않는다. 기존 매핑이 그대로여야 한다.
        int status = mvc.perform(get("/integrity")).andReturn().getResponse().getStatus();
        assertThat(status).isNotEqualTo(503);
    }

    @Test
    void theTimeoutsInApplicationYmlKeepAFrozenDatabaseFromHoldingRequestsForLong() {
        // 실제로 서비스가 쓰는 application.yml을 읽는다. 값을 예전(연결 대기 30초, 소켓 타임아웃 없음)으로 되돌리면 실패해야 한다.
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new PropertiesPropertySource("application.yml", yaml.getObject()));
        PropertySourcesPropertyResolver resolver = new PropertySourcesPropertyResolver(sources);

        long poolWaitMs = resolver.getRequiredProperty("spring.datasource.hikari.connection-timeout", Long.class);
        String url = resolver.getRequiredProperty("spring.datasource.url");

        // 서비스 간 호출의 읽기 타임아웃이 5초이므로, 호출받는 쪽이 그보다 먼저 실패해야 한다.
        assertThat(poolWaitMs).as("연결 대기 제한(ms)").isBetween(1000L, 4000L);
        assertThat(urlParam(url, "socketTimeout")).as("JDBC 소켓 타임아웃(ms)").isBetween(1000L, 6000L);
        assertThat(urlParam(url, "connectTimeout")).as("JDBC 연결 타임아웃(ms)").isBetween(500L, 3000L);
    }

    private static long urlParam(String url, String name) {
        Matcher m = Pattern.compile("[?&]" + name + "=(\\d+)").matcher(url);
        assertThat(m.find()).as("JDBC URL에 " + name + "이 있어야 한다: " + url).isTrue();
        return Long.parseLong(m.group(1));
    }
}
