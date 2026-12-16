package com.yeogong.demo.notice.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.notice.port.NoticePort;
import com.yeogong.demo.appversion.port.AppVersionPort;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.event.event.MaintenanceRedisEvictEvent;
import com.yeogong.demo.event.event.UrgentNoticeCacheEvictEvent;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.NoticeUpdatePolicy;
import com.yeogong.demo.notice.dto.NoticeCreateRequest;
import com.yeogong.demo.notice.dto.NoticeDetailResponse;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.notice.dto.NoticeUpdateRequest;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.policy.RefundPolicy;
import com.yeogong.demo.payment.policy.RefundPolicyResponse;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.notice.port.UrgentNoticeCache;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class NoticeService {

    // 폴링 조회가 캐치하는 타입 — URGENT/APP_UPDATE와 마찬가지로 MAINTENANCE도 폴링 대상이다.
    private static final List<NoticeType> URGENT_POLL_TYPES = List.of(NoticeType.APP_UPDATE, NoticeType.URGENT, NoticeType.MAINTENANCE);

    // targetPlatforms가 필수인 타입(업데이트/점검 성격의 폴링 타입과 동일).
    private static final Set<NoticeType> TARGET_PLATFORM_REQUIRED_TYPES =
            EnumSet.of(NoticeType.APP_UPDATE, NoticeType.URGENT, NoticeType.MAINTENANCE);

    // APP_UPDATE(업데이트)는 스토어 심사를 거치는 네이티브 앱에만 해당하는 개념이라
    // ALL(웹 포함)을 허용하지 않는다. URGENT/MAINTENANCE는 ALL까지 허용.
    private static final Set<DeviceType> APP_UPDATE_ALLOWED_PLATFORMS = EnumSet.of(DeviceType.IOS, DeviceType.ANDROID);

    private final NoticePort noticePort;
    private final PerformancePort performancePort;
    private final AppVersionPort appVersionPort;
    private final MemberService memberService;
    private final UrgentNoticeCache noticeRedisService;
    private final OutboxEventPublisher outboxEventPublisher;

    @Transactional
    public void saveNotice(NoticeCreateRequest request) {
        validateTypeSpecificFields(request.getType(), request.getUpdatePolicy(), request.getTargetPlatforms());
        validateMaintenanceStartDate(request.getType(), request.getMaintenanceStartDate(), request.getExpireDate());
        AppVersion appVersion = findAppVersion(request.getAppVersionId());

        Member writer = memberService.securityMemberRead();
        Notice notice = noticePort.save(new Notice(
                writer,
                request.getType(),
                request.getTitle(),
                request.getContent(),
                request.getExpireDate(),
                request.getMaintenanceStartDate(),
                request.getUpdatePolicy(),
                request.getTargetPlatforms(),
                request.getMemberType(),
                appVersion));

        // 방금 등록한 공고가 폴링 조회 대상 타입이면 캐시를 비운다 — 캐시는 이제 "만료 안 된 것
        // 전체" 목록이라, 새로 생긴 한 건만으로는 전체 목록을 재구성할 수 없다(리스트에 이미 담겨
        // 있던 다른 공고들을 알 수 없으므로). 그냥 무효화해서 다음 폴링 요청이 DB에서 전체 목록을
        // 다시 채워 넣게 한다(evictUrgentNotice의 write-back 경로는 getActiveUrgentNotices 참고).
        // 이건 "긴급 공지 배너" 캐시(notice:urgent)이고, 실제 점검 차단용 캐시는 별개로
        // MaintenanceCacheService(로컬 캐시)가 채운다 — Notice에 통합됐어도 두 캐시의 책임은 분리돼 있다.
        if (URGENT_POLL_TYPES.contains(notice.getType())) {
            outboxEventPublisher.publish(OutboxEventType.URGENT_NOTICE_CACHE_EVICT, new UrgentNoticeCacheEvictEvent());
        }
        // MaintenanceCacheService에 남은 "점검 없음" 결과를 지워, 지금 시작하는 점검이 캐시 만료
        // 시간만큼 늦게 걸리지 않게 한다.
        if (notice.getType() == NoticeType.MAINTENANCE) {
            notice.getTargetPlatforms().forEach(os ->
                    outboxEventPublisher.publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(os)));
        }
    }

    // 관리자 공고 수정. 기존 행을 그대로 변경한다. 수정 전/후 타입 중 하나라도 폴링
    // 대상(APP_UPDATE/URGENT/MAINTENANCE)이면 캐시가 낡은 내용을 들고 있을 수 있으므로 무조건 비워서,
    // 다음 폴링 요청이 DB에서 다시 정답을 채워 넣게 한다. MAINTENANCE 타입이면 점검 차단용 캐시
    // (maintenance:{OS})도 수정 전/후 targetPlatforms 전부에 대해 무효화한다.
    @Transactional
    public void updateNotice(Long id, NoticeUpdateRequest request) {
        validateTypeSpecificFields(request.getType(), request.getUpdatePolicy(), request.getTargetPlatforms());
        validateMaintenanceStartDate(request.getType(), request.getMaintenanceStartDate(), request.getExpireDate());

        Notice notice = findById(id);
        AppVersion appVersion = findAppVersion(request.getAppVersionId());
        boolean wasPollTarget = URGENT_POLL_TYPES.contains(notice.getType());
        boolean wasMaintenanceType = notice.getType() == NoticeType.MAINTENANCE;
        Set<DeviceType> maintenancePlatformsToEvict = wasMaintenanceType
                ? new LinkedHashSet<>(notice.getTargetPlatforms()) : new LinkedHashSet<>();

        notice.update(
                request.getType(),
                request.getTitle(),
                request.getContent(),
                request.getExpireDate(),
                request.getMaintenanceStartDate(),
                request.getUpdatePolicy(),
                request.getTargetPlatforms(),
                request.getMemberType(),
                appVersion);

        if (wasPollTarget || URGENT_POLL_TYPES.contains(notice.getType())) {
            outboxEventPublisher.publish(OutboxEventType.URGENT_NOTICE_CACHE_EVICT, new UrgentNoticeCacheEvictEvent());
        }
        if (notice.getType() == NoticeType.MAINTENANCE) {
            maintenancePlatformsToEvict.addAll(notice.getTargetPlatforms());
        }
        maintenancePlatformsToEvict.forEach(os ->
                outboxEventPublisher.publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(os)));
    }

    // 관리자 공고 삭제(하드 삭제). MAINTENANCE 타입이면 점검 차단용 캐시도 삭제 전
    // targetPlatforms 전부에 대해 무효화한다.
    @Transactional
    public void deleteNotice(Long id) {
        Notice notice = findById(id);
        boolean wasPollTarget = URGENT_POLL_TYPES.contains(notice.getType());
        boolean wasMaintenanceType = notice.getType() == NoticeType.MAINTENANCE;
        Set<DeviceType> maintenancePlatformsToEvict = wasMaintenanceType
                ? new LinkedHashSet<>(notice.getTargetPlatforms()) : Set.of();

        noticePort.delete(notice);

        if (wasPollTarget) {
            outboxEventPublisher.publish(OutboxEventType.URGENT_NOTICE_CACHE_EVICT, new UrgentNoticeCacheEvictEvent());
        }
        maintenancePlatformsToEvict.forEach(os ->
                outboxEventPublisher.publish(OutboxEventType.MAINTENANCE_REDIS_EVICT, new MaintenanceRedisEvictEvent(os)));
    }

    @Transactional(readOnly = true)
    public NoticeListResponse getAdminList(NoticeListRequest request) {
        return noticePort.getList(request);
    }

    @Transactional(readOnly = true)
    public NoticeDetailResponse getAdminDetail(Long id) {
        return NoticeDetailResponse.from(findById(id));
    }

    // 일반 화면(비관리자)용 커서 목록 조회. 관리자 목록/폴링
    // 조회와는 별개의 공개 API로, 만료 여부와 무관하게 전체 이력을 최신순으로 보여준다.
    @Transactional(readOnly = true)
    public NoticePublicListResponse getPublicList(NoticePublicListRequest request) {
        return noticePort.getPublicList(request);
    }

    // 클라이언트가 폴링(HTTP polling, long polling 아님)으로 주기 호출하는 엔드포인트가
    // 쓴다. APP_UPDATE/URGENT/MAINTENANCE 타입 중 아직 만료되지 않은 것 전부를 반환한다("최신
    // 1건"이 아니라 "만료 안 된 전체"). 없으면 빈 리스트. Redis를 먼저 확인해 대부분의 폴링
    // 요청이 DB를 타지 않게 하고, 캐시 미스(앱 재기동 직후 등)에만 DB를 조회한 뒤 그 결과로 캐시를
    // 다시 채운다(write-back). 캐시가 비어 있는 순간에는 폴링 특성상 여러 요청이 동시에 미스를 겪고
    // 동시에 write-back을 시도할 수 있으므로, 이미 다른 요청이 먼저 채워놨다면 다시 덮어쓰지
    // 않도록(saveUrgentNoticesIfAbsent = SETNX) 한다.
    //
    // 캐시 자체는 플랫폼 구분 없이 "만료 안 된 것 전부"를 하나로 담는다 — 대상 플랫폼별로 캐시를
    // 나누지 않고, 요청 시점에 넘어온 platform으로 인메모리 필터링만 한다(아래 오버로드 참고).
    // 그래야 캐시 적중률이 플랫폼 수만큼 나뉘지 않고, 대부분의 트래픽이 하나의 캐시 엔트리를 공유한다.
    @Transactional(readOnly = true)
    public List<NoticeResponse> getActiveUrgentNotices() {
        Optional<List<NoticeResponse>> cached = noticeRedisService.getUrgentNotices();
        if (cached.isPresent()) {
            return cached.get();
        }

        List<NoticeResponse> fromDb = noticePort
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, LocalDateTime.now())
                .stream()
                .map(NoticeResponse::from)
                .toList();
        noticeRedisService.saveUrgentNoticesIfAbsent(fromDb);
        return fromDb;
    }

    // 사용자 요청 — 폴링 대상(APP_UPDATE/URGENT/MAINTENANCE)은 어차피 targetPlatforms가 항상 필수라
    // 애초에 특정 플랫폼을 겨냥하고 등록되는데, 클라이언트가 자기와 무관한 다른 플랫폼 전용 공지까지
    // 받아볼 이유가 없다. 그래서 GET /notice/urgent는 요청의 User-Agent로 판별한 platform과
    // targetPlatforms가 겹치는(또는 ALL 대상인) 것만 걸러서 내려준다. 캐시는 위 getActiveUrgentNotices()
    // 가 채운 "전체" 리스트를 그대로 재사용하고 필터링은 매 요청마다 메모리에서만 수행한다 — 플랫폼별로
    // 캐시를 쪼개지 않기 위해서다(그러면 각 플랫폼이 서로 다른 캐시 미스 타이밍을 갖게 돼 write-back
    // 경쟁이 늘어난다).
    @Transactional(readOnly = true)
    public List<NoticeResponse> getActiveUrgentNotices(DeviceType platform) {
        return getActiveUrgentNotices().stream()
                .filter(notice -> isTargeted(notice, platform))
                .toList();
    }

    private boolean isTargeted(NoticeResponse notice, DeviceType platform) {
        List<DeviceType> targetPlatforms = notice.getTargetPlatforms();
        return targetPlatforms != null
                && (targetPlatforms.contains(platform) || targetPlatforms.contains(DeviceType.ALL));
    }

    @Transactional(readOnly = true)
    public NoticeResponse getLatestNotice(Long performanceId, NoticeType type) {
        if (performanceId != null) {
            return getCancelRefundNotice(performanceId);
        }
        if (type == NoticeType.SETTLEMENT_GUIDE) {
            return getSettlementGuide();
        }
        throw new IllegalArgumentException("performanceId 또는 type(SETTLEMENT_GUIDE)이 필요합니다.");
    }

    private NoticeResponse getCancelRefundNotice(Long performanceId) {
        Performance performance = performancePort.findPerformanceById(performanceId);
        NoticeType resolvedType = isFree(performance) ? NoticeType.CANCEL_REFUND_FREE : NoticeType.CANCEL_REFUND_PAID;
        Notice notice = noticePort.findFirstByTypeOrderByCreateDateDesc(resolvedType)
                .orElseThrow(() -> new ResourceNotFoundException("해당 공연 유형의 취소 환불 규정이 존재하지 않습니다."));
        // 유료 공연은 실제로 일수 기준 환불 비율이 적용되므로, 관리자가 쓴 안내문
        // 뒤에 RefundPolicy(코드 상수)로 생성한 표를 항상 덧붙인다. 무료 공연(CANCEL_REFUND_FREE)은
        // 애초에 환불할 금액이 없어(price=0) 비율 표가 의미 없으므로 그대로 둔다.
        if (resolvedType == NoticeType.CANCEL_REFUND_PAID) {
            return NoticeResponse.withAppendedContent(notice, RefundPolicy.describe());
        }
        return NoticeResponse.from(notice);
    }

    // 환불 비율 조회 API. Order.calculateRefundAmount()가 실제로 쓰는 코드 상수를
    // 그대로 노출한다(위 getCancelRefundNotice가 덧붙이는 문구와 동일한 출처). DB 조회가 필요 없는
    // 순수 계산값이라 트랜잭션을 열지 않는다.
    public RefundPolicyResponse getRefundPolicy() {
        return RefundPolicyResponse.current();
    }

    private NoticeResponse getSettlementGuide() {
        Member member = memberService.securityMemberRead();
        if (member == null || (member.getMemberType() != MemberType.CREATOR
                && member.getMemberType() != MemberType.MASTER)) {
            throw new AccessForbiddenException("정산 방법 안내는 크리에이터 이상의 권한이 필요합니다.");
        }
        Notice notice = noticePort.findFirstByTypeOrderByCreateDateDesc(NoticeType.SETTLEMENT_GUIDE)
                .orElseThrow(() -> new ResourceNotFoundException("정산 방법 안내가 존재하지 않습니다."));
        return NoticeResponse.from(notice);
    }

    private boolean isFree(Performance performance) {
        return performance.getPrice() == null || performance.getPrice() <= 0L;
    }

    private Notice findById(Long id) {
        return noticePort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 공고입니다. id=" + id));
    }

    private AppVersion findAppVersion(Long appVersionId) {
        return appVersionPort.findById(appVersionId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 앱 버전입니다. id=" + appVersionId));
    }

    // updatePolicy/targetPlatforms는 타입별로 필수/금지 여부가 다르다.
    // - APP_UPDATE: updatePolicy 필수, targetPlatforms 필수(비어있으면 안 됨) + ALL 불가(IOS/ANDROID만).
    // - URGENT/MAINTENANCE: updatePolicy는 사용하지 않음(비워야 함), targetPlatforms 필수(IOS/ANDROID/ALL 전부 허용).
    // - 그 외 타입(CANCEL_REFUND_FREE/PAID, SETTLEMENT_GUIDE): 둘 다 사용하지 않음(비워야 함).
    private void validateTypeSpecificFields(NoticeType type, NoticeUpdatePolicy updatePolicy,
                                             List<DeviceType> targetPlatforms) {
        boolean hasTargetPlatforms = targetPlatforms != null && !targetPlatforms.isEmpty();

        if (type == NoticeType.APP_UPDATE) {
            if (updatePolicy == null) {
                throw new IllegalArgumentException("APP_UPDATE 타입은 updatePolicy(RECOMMENDED/FORCED)가 필수입니다.");
            }
            if (!hasTargetPlatforms) {
                throw new IllegalArgumentException("APP_UPDATE 타입은 targetPlatforms가 필수입니다.");
            }
            if (!APP_UPDATE_ALLOWED_PLATFORMS.containsAll(targetPlatforms)) {
                throw new IllegalArgumentException("APP_UPDATE 타입의 targetPlatforms는 IOS/ANDROID만 허용됩니다(ALL 불가).");
            }
            return;
        }

        if (TARGET_PLATFORM_REQUIRED_TYPES.contains(type)) {
            if (updatePolicy != null) {
                throw new IllegalArgumentException(type + " 타입은 updatePolicy를 지정할 수 없습니다.");
            }
            if (!hasTargetPlatforms) {
                throw new IllegalArgumentException(type + " 타입은 targetPlatforms가 필수입니다.");
            }
            return;
        }

        if (updatePolicy != null) {
            throw new IllegalArgumentException(type + " 타입은 updatePolicy를 지정할 수 없습니다.");
        }
        if (hasTargetPlatforms) {
            throw new IllegalArgumentException(type + " 타입은 targetPlatforms를 지정할 수 없습니다.");
        }
    }

    // MAINTENANCE 타입만 점검 시작 일시가 필수이고(종료는 expireDate
    // 재사용), 시작이 종료(expireDate)보다 늦으면 안 된다. 그 외 타입은 지정할 수 없다.
    private void validateMaintenanceStartDate(NoticeType type, LocalDateTime maintenanceStartDate, LocalDateTime expireDate) {
        if (type == NoticeType.MAINTENANCE) {
            if (maintenanceStartDate == null) {
                throw new IllegalArgumentException("MAINTENANCE 타입은 점검 시작 일시(maintenanceStartDate)가 필수입니다.");
            }
            if (expireDate != null && !maintenanceStartDate.isBefore(expireDate)) {
                throw new IllegalArgumentException("점검 시작 일시는 종료 일시(expireDate)보다 이전이어야 합니다.");
            }
            return;
        }

        if (maintenanceStartDate != null) {
            throw new IllegalArgumentException(type + " 타입은 maintenanceStartDate를 지정할 수 없습니다.");
        }
    }
}
