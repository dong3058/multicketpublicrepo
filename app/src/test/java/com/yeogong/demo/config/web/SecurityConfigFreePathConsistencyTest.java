package com.yeogong.demo.config.web;

import com.yeogong.demo.security.filter.JwtAuthPathPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code SecurityConfig.freePath}(인가 레벨 permitAll)와 {@link JwtAuthPathPolicy#FREE_PASS_PATH}
 * (필터 레벨 shouldNotFilter)는 별개의 목록이지만 항상 같이 맞춰져 있어야 한다 — 두 클래스의
 * javadoc에 명시된 불변 조건을 코드로도 강제한다.
 *
 * <p>한쪽에만 열려 있으면 다른 쪽에서 막힌다: {@code freePath}에만 있으면 {@code JwtAuthFilter}가
 * 토큰 없음을 이유로 400을 던지고, {@code FREE_PASS_PATH}에만 있으면(=필터는 건너뛰지만 인가는
 * permitAll이 아닌 상태) {@code anyRequest().authenticated()}가 SecurityContext가 비어 있다는
 * 이유로 막는다(task.md 1번 — 실제로 {@code /member/logout}이 이 상태였다가 이 테스트와 함께
 * 수정됨).</p>
 */
class SecurityConfigFreePathConsistencyTest {

    @Test
    @DisplayName("JwtAuthPathPolicy.FREE_PASS_PATH의 모든 경로는 SecurityConfig.freePath에도 permitAll로 열려 있어야 한다")
    void everyFreePassPathIsCoveredBySecurityConfigFreePath() throws Exception {
        List<String> freePath = readFreePath();

        for (String freePassPath : JwtAuthPathPolicy.FREE_PASS_PATH) {
            boolean covered = freePath.stream().anyMatch(pattern ->
                    pattern.equals(freePassPath)
                            || pattern.equals(freePassPath + "/**")
                            || pattern.equals(freePassPath + "/*"));

            assertThat(covered)
                    .as("JwtAuthPathPolicy.FREE_PASS_PATH의 '%s'가 SecurityConfig.freePath에는 없음 — " +
                            "필터는 건너뛰지만 인가 레벨에서 authenticated()에 막힐 수 있다", freePassPath)
                    .isTrue();
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> readFreePath() throws Exception {
        Field field = SecurityConfig.class.getDeclaredField("freePath");
        field.setAccessible(true);
        return Arrays.asList((String[]) field.get(null));
    }
}
