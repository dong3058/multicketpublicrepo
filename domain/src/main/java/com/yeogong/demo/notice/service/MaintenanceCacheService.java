package com.yeogong.demo.notice.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.yeogong.demo.notice.port.NoticePort;
import com.yeogong.demo.userlog.domain.DeviceType;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 점검(MAINTENANCE 공고) L1(인메모리, Caffeine) 캐시 — {@code MaintenanceFilter}가 매 요청 DB 대신 이 캐시를 조회한다.
 *
 * <p>점검이 없는 평상시에도 모든 요청이 DB를 조회하던 문제(k6 부하 테스트에서 DB 커넥션 고갈 원인으로 확인)를 막으려고,
 * 플랫폼별 조회 결과를 최초 조회 시 저장해 재사용한다. 저장하는 값은 "진행 중이거나 다음에 시작할 점검" 1건
 * (없으면 empty)이고, 실제 차단 여부는 꺼낼 때마다 지금 시각과 시작~종료 구간을 비교해 판단한다.</p>
 *
 * <p>만료: 기본 {@link #MAX_CACHE_DURATION}이지만, 다음에 시작할 점검이 있으면 그 시작 시각에, 진행 중인 점검이면
 * 그 종료 시각에 맞춰 더 일찍 만료한다({@link #expireAfter}) — 시작 시각이 미래인 점검은 등록·수정·삭제처럼
 * 무효화 이벤트가 없어 캐시 시간만큼 늦게 걸릴 수 있고, 진행 중인 점검이 끝날 때 이어서 시작하는 다른 점검을 놓치지
 * 않기 위해서다.</p>
 *
 * <p>무효화: 관리자가 점검 공고를 등록·수정·삭제하면 outbox({@code MAINTENANCE_REDIS_EVICT})를 소비한 인스턴스가 이
 * 캐시를 비운다. 인스턴스마다 캐시가 따로라 다른 인스턴스는 {@link #MAX_CACHE_DURATION} 안에서 늦게 반영될 수 있다.</p>
 */
@Service
public class MaintenanceCacheService {

    /** 점검 변경이 다른 인스턴스에 늦어도 이 시간 안에는 반영되도록 거는 상한. */
    static final Duration MAX_CACHE_DURATION = Duration.ofMinutes(10);

    private final LoadingCache<DeviceType, Optional<ScheduledMaintenance>> cache;

    public MaintenanceCacheService(NoticePort noticePort) {
        this.cache = Caffeine.newBuilder()
                .maximumSize(DeviceType.values().length)
                .expireAfter(new Expiry<DeviceType, Optional<ScheduledMaintenance>>() {
                    @Override
                    public long expireAfterCreate(DeviceType targetOs, Optional<ScheduledMaintenance> maintenance,
                                                  long currentTime) {
                        return expireAfter(maintenance, LocalDateTime.now()).toNanos();
                    }

                    @Override
                    public long expireAfterUpdate(DeviceType targetOs, Optional<ScheduledMaintenance> maintenance,
                                                  long currentTime, long currentDuration) {
                        return expireAfter(maintenance, LocalDateTime.now()).toNanos();
                    }

                    // 조회만으로는 만료 시간을 늘리지 않는다 — 저장 시점 기준으로 계산한 시각에 그대로 만료된다.
                    @Override
                    public long expireAfterRead(DeviceType targetOs, Optional<ScheduledMaintenance> maintenance,
                                                long currentTime, long currentDuration) {
                        return currentDuration;
                    }
                })
                .build(targetOs -> noticePort.findCurrentOrUpcomingMaintenance(targetOs, LocalDateTime.now())
                        .map(notice -> new ScheduledMaintenance(
                                notice.getContent(), notice.getMaintenanceStartDate(), notice.getExpireDate())));
    }

    /** 진행 중인 점검 — 차단 응답 본문에 쓰는 값만 담는다. */
    public record ActiveMaintenance(String description, LocalDateTime endDate) {
    }

    /** 캐시에 담는 값 — 진행 중이거나 다음에 시작할 점검 1건. */
    record ScheduledMaintenance(String description, LocalDateTime startDate, LocalDateTime endDate) {

        boolean isActiveAt(LocalDateTime now) {
            return !now.isBefore(startDate) && !now.isAfter(endDate);
        }
    }

    /** 해당 플랫폼 대상으로 지금 진행 중인 점검. 시작 전이거나 이미 끝났으면 empty. */
    public Optional<ActiveMaintenance> getActiveMaintenance(DeviceType targetOs) {
        LocalDateTime now = LocalDateTime.now();
        return cache.get(targetOs)
                .filter(maintenance -> maintenance.isActiveAt(now))
                .map(maintenance -> new ActiveMaintenance(maintenance.description(), maintenance.endDate()));
    }

    public void invalidate(DeviceType targetOs) {
        cache.invalidate(targetOs);
    }

    /**
     * 캐시 항목의 만료 시간 — {@link #MAX_CACHE_DURATION}과 "다음 상태가 바뀌는 시각(시작 전이면 시작, 진행 중이면 종료)"까지
     * 남은 시간 중 짧은 쪽. 이미 지난 시각이면 0이라 다음 조회에서 바로 다시 읽는다.
     */
    static Duration expireAfter(Optional<ScheduledMaintenance> maintenance, LocalDateTime now) {
        if (maintenance.isEmpty()) {
            return MAX_CACHE_DURATION;
        }
        ScheduledMaintenance scheduled = maintenance.get();
        LocalDateTime nextChange = now.isBefore(scheduled.startDate()) ? scheduled.startDate() : scheduled.endDate();
        Duration untilChange = Duration.between(now, nextChange);
        if (untilChange.isNegative()) {
            return Duration.ZERO;
        }
        return untilChange.compareTo(MAX_CACHE_DURATION) < 0 ? untilChange : MAX_CACHE_DURATION;
    }
}
