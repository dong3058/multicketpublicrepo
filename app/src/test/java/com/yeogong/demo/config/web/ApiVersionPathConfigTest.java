package com.yeogong.demo.config.web;

import com.yeogong.demo.ticket.controller.TicketController;
import com.yeogong.demo.ticket.controller.TicketV3Controller;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;

import java.util.Map;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ApiVersionPathConfig — 전역 /api/v1 prefix 대상")
class ApiVersionPathConfigTest {

    /** 등록된 prefix를 읽으려고 protected 메서드를 연다. */
    private static class ExposedConfigurer extends PathMatchConfigurer {
        Map<String, Predicate<Class<?>>> prefixes() {
            return getPathPrefixes();
        }
    }

    @Test
    @DisplayName("v1 티켓 컨트롤러에는 붙고, 전체 경로를 직접 적은 v3 티켓 컨트롤러에는 붙지 않는다")
    void v3ControllerIsExcluded() {
        ExposedConfigurer configurer = new ExposedConfigurer();
        new ApiVersionPathConfig().configurePathMatch(configurer);

        Predicate<Class<?>> v1Target = configurer.prefixes().get("/api/v1");

        assertThat(v1Target.test(TicketController.class)).isTrue();
        assertThat(v1Target.test(TicketV3Controller.class)).isFalse();
    }
}
