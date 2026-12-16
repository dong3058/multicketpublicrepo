package com.yeogong.demo.config.batch;

import io.sentry.Sentry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.SkipListener;

/**
 * 파티션 배치 공용 SkipListener 베이스 — 로그/Sentry 전송이라는 공통 처리는 여기서 하고, "스킵된
 * 아이템에서 어떤 id를 뽑아 보여줄지"만 배치마다 다루는 엔티티에 맞게 서브클래스가 정한다.
 *
 * <p>배치마다 item 타입(orderId, performanceId, 정산 후보 리스트 등)이 달라 {@code item.toString()}만으로는
 * 어떤 레코드에서 스킵이 났는지 바로 알 수 없다 — {@link #describeReadItem}/{@link #describeWriteItem}로
 * 각 배치가 실제 식별자를 뽑아 로그·Sentry 메시지에 남긴다.</p>
 */
@Slf4j
public abstract class AbstractIdSkipListener<T, S> implements SkipListener<T, S> {

    private final String batchName;

    protected AbstractIdSkipListener(String batchName) {
        this.batchName = batchName;
    }

    @Override
    public void onSkipInRead(Throwable t) {
        log.error("[BatchSkip:{}] read 단계 스킵 — reason={}", batchName, t.getMessage(), t);
        Sentry.captureException(t);
    }

    @Override
    public void onSkipInProcess(T item, Throwable t) {
        log.error("[BatchSkip:{}] process 단계 스킵 — {}, reason={}", batchName, describeReadItem(item), t.getMessage(), t);
        Sentry.captureException(t);
    }

    @Override
    public void onSkipInWrite(S item, Throwable t) {
        log.error("[BatchSkip:{}] write 단계 스킵 — {}, reason={}", batchName, describeWriteItem(item), t.getMessage(), t);
        Sentry.captureException(t);
    }

    /** read 단계 통과 후(=process 단계 입력) 아이템에서 로그에 남길 식별자를 뽑는다. */
    protected abstract Object describeReadItem(T item);

    /** write 단계 입력 아이템에서 로그에 남길 식별자를 뽑는다. */
    protected abstract Object describeWriteItem(S item);
}
