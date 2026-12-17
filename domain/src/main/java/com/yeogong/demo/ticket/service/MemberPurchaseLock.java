package com.yeogong.demo.ticket.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 회원 단위 예매 락 — 같은 회원의 예매 요청을 한 번에 하나씩 순차 처리한다.
 *
 * <p>인당 구매 제한은 "이 회원이 해당 회차에 이미 예매한 누적 매수 + 이번 요청 매수 &lt;= 인당 최대 매수"로
 * 검사한다({@link TicketOrderTransactionService#createOrderAndDeduct}). 이 "조회 후 판단" 검사는 같은 회원의
 * 요청 두 건이 동시에 실행되면 둘 다 상대의 주문을 보지 못하고 통과해 한도를 넘길 수 있다. 예전에는 DB 부분
 * 유니크 인덱스(회원+회차당 활성 주문 1건)가 이를 막았지만, 누적 매수 정책에서는 주문 여러 건이 정상이라
 * 인덱스로 표현할 수 없어 애플리케이션 락으로 바꿨다.</p>
 *
 * <p><b>단일 인스턴스 전제</b> — 락이 JVM 메모리에만 있으므로 앱 인스턴스가 2대 이상이면 서로 다른 인스턴스로
 * 들어온 같은 회원의 요청은 막지 못한다(DB 유니크 인덱스 {@code uq_orders_member_ticket_date_active}는
 * changelog 098에서 제거돼 DB 차원의 방어선도 없다). 인스턴스를 늘리기 전에 Redisson
 * 분산락({@code @DistributedLock}, 회원 id 키, 트랜잭션 바깥)으로 바꿔야 한다.</p>
 *
 * <p><b>락 범위는 트랜잭션 커밋보다 넓어야 한다</b> — 락이 커밋 전에 풀리면 다음 요청이 아직 커밋되지 않은
 * 주문을 못 보고 누적 매수를 적게 센다. 호출부({@link TicketPurchaseService#purchase})에는 트랜잭션이 없고,
 * 람다 안의 {@code createOrderAndDeduct}가 별도 빈의 {@code @Transactional}이라 람다가 반환될 때 이미
 * 커밋이 끝나 있다.</p>
 *
 * <p><b>키 삭제</b> — 회원마다 락 객체가 영구히 쌓이지 않도록, 락을 쓰는(대기 중 포함) 요청 수를 참조 카운트로
 * 세고 마지막 요청이 나갈 때 캐시에서 키를 지운다. 증가·감소·삭제를 모두 {@code asMap().compute}(키 단위 원자
 * 연산) 안에서 하므로 "다른 요청이 락 객체를 막 꺼낸 순간 키가 지워져 새 락이 하나 더 생기는" 경쟁이 없다.
 * 같은 이유로 시간 기반 만료({@code expireAfterAccess})나 크기 제한({@code maximumSize})은 쓰지 않는다 —
 * 사용 중인 락이 캐시에서 밀려나면 같은 회원에게 락이 두 개 생겨 두 요청이 동시에 들어간다.</p>
 *
 * <p>{@code ReentrantLock}을 쓰는 이유 — 가상 스레드를 켜더라도 Java 21에서 {@code synchronized}와 달리
 * 대기·블로킹 중에 캐리어 스레드를 붙잡지(pinning) 않는다. {@code compute} 람다 안에서는 객체 생성과
 * 카운트 증감만 하고 블로킹 작업을 넣지 않는다.</p>
 */
@Component
@Slf4j
public class MemberPurchaseLock {

    /**
     * 같은 회원의 앞선 요청이 끝나기를 기다리는 최대 시간. 예매 트랜잭션은 보통 1초 안에 끝나므로, 중복 클릭은
     * 앞 요청 커밋 후 누적 매수 검사에서 정확한 사유로 거절되고, 비정상적으로 오래 걸리는 경우만 대기 초과로 거절된다.
     */
    private static final Duration DEFAULT_WAIT_TIME = Duration.ofSeconds(7);

    private final Cache<Long, LockEntry> locks = Caffeine.newBuilder().build();
    private final Duration waitTime;

    public MemberPurchaseLock() {
        this(DEFAULT_WAIT_TIME);
    }

    MemberPurchaseLock(Duration waitTime) {
        this.waitTime = waitTime;
    }

    /**
     * 회원 락을 잡은 상태에서 task를 실행하고 결과를 반환한다.
     *
     * @throws TicketException 대기 시간 안에 락을 잡지 못했거나 대기 중 인터럽트된 경우
     */
    public <T> T executeWithLock(Long memberId, Supplier<T> task) {
        LockEntry entry = retain(memberId);
        try {
            boolean acquired;
            try {
                acquired = entry.lock.tryLock(waitTime.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TicketException("예매 처리가 중단되었습니다. 다시 시도해주세요.");
            }
            if (!acquired) {
                log.warn("회원 예매 락 대기 시간 초과 - memberId={}", memberId);
                throw new TicketException("이미 처리 중인 예매 요청이 있습니다. 잠시 후 다시 시도해주세요.");
            }
            try {
                return task.get();
            } finally {
                entry.lock.unlock();
            }
        } finally {
            release(memberId);
        }
    }

    /** 현재 캐시에 남아 있는 회원 키 수 — 키 삭제 검증용. */
    int activeKeyCount() {
        return locks.asMap().size();
    }

    private LockEntry retain(Long memberId) {
        return locks.asMap().compute(memberId, (id, existing) -> {
            LockEntry entry = existing != null ? existing : new LockEntry();
            entry.refCount++;
            return entry;
        });
    }

    private void release(Long memberId) {
        locks.asMap().computeIfPresent(memberId, (id, entry) -> {
            entry.refCount--;
            return entry.refCount == 0 ? null : entry;
        });
    }

    /** refCount는 compute 람다 안(키 단위로 직렬화됨)에서만 읽고 쓴다. */
    private static final class LockEntry {
        private final ReentrantLock lock = new ReentrantLock();
        private int refCount;
    }
}
