package com.yeogong.demo.config.batch;

import org.springframework.batch.core.scope.context.StepSynchronizationManager;
import org.springframework.batch.core.step.item.KeyGenerator;

import java.util.List;

/**
 * 파티션 배치 공용 — {@code .faultTolerant()}는 {@code .retry()}를 안 걸어도 청크 롤백 시 "어떤
 * 아이템이 범인인지" 스캔하려고 내부적으로 {@code RetryContextCache}를 쓰는데, 기본 키가 아이템 값
 * 그대로다. 이 캐시는 Step 빈(싱글톤)에 붙어 JVM이 떠있는 동안 영구 보존되므로(완전히 소진된
 * 재시도는 일부러 캐시에서 안 지움), 같은 아이템(예: orderId)이 완전히 다른 JobExecution(관리자
 * 재시작이든, 전혀 다른 날짜의 배치든)에서 다시 등장해도 캐시된 예외를 그대로 재throw해버려 실제로는
 * 재처리를 안 한다 — 애플리케이션을 재기동하지 않는 한 영원히 재현된다(KopisDailyJobRestartIntegrationTest에서
 * 재현·확인함).
 *
 * <p>JobExecutionId를 키에 섞어 실행마다 사실상 별개 캐시로 만든다 — 청크 내 스캔(같은 실행 동안
 * "이미 봤던 아이템" 식별)은 그 실행 내내 JobExecutionId가 고정이라 정상 동작한다.</p>
 *
 * <p>{@code .keyGenerator(JobExecutionScopedRetryKeyGenerator::scopeToCurrentJobExecution)}으로
 * 붙여 쓴다 — {@code .faultTolerant()}를 쓰는 모든 파티션 Worker Step에 공통으로 적용 대상이다.</p>
 */
public final class JobExecutionScopedRetryKeyGenerator implements KeyGenerator {

    @Override
    public Object getKey(Object item) {
        return scopeToCurrentJobExecution(item);
    }

    public static Object scopeToCurrentJobExecution(Object item) {
        Long jobExecutionId = StepSynchronizationManager.getContext().getStepExecution().getJobExecutionId();
        return List.of(item, jobExecutionId);
    }
}
