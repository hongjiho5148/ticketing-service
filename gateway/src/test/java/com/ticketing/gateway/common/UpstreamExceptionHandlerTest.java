package com.ticketing.gateway.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * 프록시 대상 서비스가 죽었을 때 게이트웨이가 안내 없는 500 대신 503을 내는지 검사한다. 서비스 없이 도는 테스트다.
 */
class UpstreamExceptionHandlerTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new UpstreamExceptionHandler())
            .build();

    /** 프록시가 대상 서비스에 못 닿을 때 던지는 예외의 모양을 흉내 낸다. */
    @RestController
    static class FailingController {
        @PostMapping("/connection-refused")
        String connectionRefused() {
            throw new ResourceAccessException("I/O error on POST request for \"http://reservation-service:8080/api/reservations\": Connection refused",
                    new ConnectException("Connection refused"));
        }

        @GetMapping("/read-timeout")
        String readTimeout() {
            throw new ResourceAccessException("I/O error on GET request for \"http://event-service:8080/api/events/1\": Read timed out",
                    new SocketTimeoutException("Read timed out"));
        }

        @GetMapping("/no-message")
        String noMessage() {
            throw new ResourceAccessException(null);
        }

        @GetMapping("/not-io")
        String notIo() {
            throw new HttpClientErrorException(org.springframework.http.HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void 연결이_거부되면_한글_안내가_담긴_503이고_잠시_뒤_재시도를_알려준다() throws Exception {
        mvc.perform(post("/connection-refused"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "3"))
                .andExpect(jsonPath("$.code").value("UPSTREAM_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("일시적으로 서비스에 연결할 수 없어요. 잠시 후 다시 시도해주세요."))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void 응답_읽기_시간이_초과돼도_같은_503이다() throws Exception {
        mvc.perform(get("/read-timeout"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "3"))
                .andExpect(jsonPath("$.code").value("UPSTREAM_UNAVAILABLE"));
    }

    @Test
    void 예외_메시지가_없어도_503이다() throws Exception {
        mvc.perform(get("/no-message"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void 연결_문제가_아닌_예외는_이_처리기가_가로채지_않는다() {
        // HttpClientErrorException은 ResourceAccessException이 아니다. 503으로 바뀌지 않고 그대로 예외로 올라가야 한다.
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> mvc.perform(get("/not-io")));
    }
}
