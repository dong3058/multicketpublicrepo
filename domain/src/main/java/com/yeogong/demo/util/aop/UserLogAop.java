package com.yeogong.demo.util.aop;

import com.yeogong.demo.userlog.metadata.overseas.CountryTabClickMetaData;
import com.yeogong.demo.userlog.metadata.search.FilterMetaData;
import com.yeogong.demo.userlog.metadata.search.SearchMetaData;
import com.yeogong.demo.userlog.MetaData;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.UserLogContext;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.userlog.metadata.performance.PerformanceViewMetaData;
import com.yeogong.demo.userlog.port.UserLogBuffer;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetailV2;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.annotation.LogUserAction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Aspect
@Slf4j
@Component
@RequiredArgsConstructor
@Order(AopOrder.USER_LOG)
public class UserLogAop {

    private final UserLogBuffer userLogBuffer;

    @AfterReturning(pointcut = "@annotation(logUserAction)", returning = "result")
    public void logUserAction(JoinPoint joinPoint, LogUserAction logUserAction, Object result) {
        Object[] args = joinPoint.getArgs();

        Member member = resolveMember(logUserAction, args);
        if (member == null) return;

        Long refId = resolveRefId(args);
        String userAgent = resolveUserAgent();
        DeviceType deviceType = resolveDeviceType(userAgent);

        UserLog userLog = UserLog.builder()
                .refType(logUserAction.refType())
                .refId(refId)
                .actionType(logUserAction.actionType())
                .actAt(LocalDateTime.now())
                .build();
        userLog.updateDeviceType(deviceType);
        userLog.updateMemberInfo(member);
        userLog.updateMetaData(resolveMetaData(logUserAction.actionType(), args, result));

        // 요청 안에서는 Redis 버퍼에만 넣는다 — outbox 적재는 UserLogFlushScheduler가 30초마다 묶음으로 한다
        // (예전엔 조회마다 outbox INSERT가 요청 안에서 나가 DB 커넥션을 점유했다). 순서가 AopOrder.USER_LOG
        // (트랜잭션보다 안쪽)라 대상 메서드에 트랜잭션이 있으면 아직 커밋 전이므로, 예전처럼 롤백되면 로그도 남지
        // 않도록 커밋 이후에 넣는다.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    appendQuietly(userLog);
                }
            });
        } else {
            appendQuietly(userLog);
        }
    }

    // 조회 로그는 통계용이라 버퍼(Redis) 장애가 조회 응답 자체를 실패시키지 않게 한다.
    private void appendQuietly(UserLog userLog) {
        try {
            userLogBuffer.append(userLog);
        } catch (RuntimeException e) {
            log.warn("[UserLog] 버퍼 적재 실패 — 로그 1건 유실: actionType={}, refId={}",
                    userLog.getActionType(), userLog.getRefId(), e);
        }
    }

    // ── member 조회 ──────────────────────────────────────────────────────────

    private Member resolveMember(LogUserAction logUserAction, Object[] args) {
        return resolveMemberFromSecurityContext();
    }

    private Member resolveMemberFromSecurityContext() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        // 인증 principal의 Member(JwtAuthFilter가 Redis 회원 캐시에서 복원)를 그대로 쓴다 — 로그에 담는 성별·지역·
        // 선호 장르·생년월일은 바뀌는 모든 경로가 커밋 직후 MemberCacheRefresher로 캐시를 갱신하므로 DB를 다시 읽을
        // 필요가 없다. 예전에는 로그인 회원의 공연 목록·상세·해외 목록 조회마다 회원 조회 SQL이 1번씩 더 나갔다.
        CustomUserDetail userDetail = (CustomUserDetail) auth.getPrincipal();
        return userDetail.getMember();
    }

    // ── refId 조회 — UserLogContext 우선, 없으면 첫 번째 Long 인자 ────────────

    private Long resolveRefId(Object[] args) {
        return Arrays.stream(args)
                .filter(arg -> arg instanceof UserLogContext)
                .map(arg -> ((UserLogContext) arg).getRefId())
                .findFirst()
                .orElseGet(() -> firstLongArg(args));
    }

    private Long firstLongArg(Object[] args) {
        return Arrays.stream(args)
                .filter(arg -> arg instanceof Long)
                .map(arg -> (Long) arg)
                .findFirst()
                .orElse(null);
    }

    // ── DeviceType ───────────────────────────────────────────────────────────

    private String resolveUserAgent() {
        return resolveHeader("User-Agent");
    }

    private String resolveHeader(String headerName) {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) return null;
        return attrs.getRequest().getHeader(headerName);
    }

    private DeviceType resolveDeviceType(String userAgent) {
        if (userAgent == null) return DeviceType.WEB;
        // 앱이 보내는 User-Agent는 "Multicket/1.0.0 (iOS)"/"(Android)" 형식의 커스텀 문자열이라
        // 실제 브라우저 UA 패턴을 매칭하는 범용 파서(ua_parser)가 필요 없다 — raw 문자열 검사로 충분하다.
        // DeviceTypeResolver와 동일한 판별 로직(중복 사본).
        String lower = userAgent.toLowerCase(Locale.ROOT);
        if (lower.contains("ios")) return DeviceType.IOS;
        if (lower.contains("android")) return DeviceType.ANDROID;
        return DeviceType.WEB;
    }

    // ── MetaData 분기 — actionType 기준으로 구현체 결정 ────────────────────────

    private MetaData resolveMetaData(ActionType actionType, Object[] args, Object result) {
        return switch (actionType) {
            case SEARCH -> {
                String keyword = firstStringArg(args);
                int count = result instanceof List<?> list ? list.size() : 0;
                yield SearchMetaData.of(keyword, count);
            }
            case TAG_CLICK -> {
                PerformancePageRequest req = Arrays.stream(args)
                        .filter(a -> a instanceof PerformancePageRequest)
                        .map(a -> (PerformancePageRequest) a)
                        .findFirst().orElse(null);
                int count = result instanceof ResponsePerformanceDto dto
                        ? dto.getPerformanceListDtoList().size() : 0;
                yield req != null
                        ? FilterMetaData.of(req.getGenre() != null ? req.getGenre().name() : null,
                                req.getRegion(), req.getStartDate(),
                                req.getIsOpenRun(), req.getPrice(), count)
                        : FilterMetaData.of(null, null, null, null, null, count);
            }
            case PERFORMANCE_VIEW -> {
                String fromScreen = resolveHeader("X-From-Screen");
                // v2(PerformanceDetailV2, #138)도 같은 메타데이터를 남긴다 — api-versioning 스킬 참고.
                if (result instanceof PerformanceDetail detail) {
                    yield PerformanceViewMetaData.of(detail, fromScreen);
                } else if (result instanceof PerformanceDetailV2 detailV2) {
                    yield PerformanceViewMetaData.of(detailV2, fromScreen);
                } else {
                    yield null;
                }
            }
            case COUNTRY_TAB_CLICK -> {
                OverseaPageRequest req = Arrays.stream(args)
                        .filter(a -> a instanceof OverseaPageRequest)
                        .map(a -> (OverseaPageRequest) a)
                        .findFirst().orElse(null);
                String countryCode = (req != null && req.getCountryTag() != null)
                        ? req.getCountryTag().name() : null;
                yield CountryTabClickMetaData.of(countryCode);
            }
            default -> null;
        };
    }

    private String firstStringArg(Object[] args) {
        return Arrays.stream(args)
                .filter(a -> a instanceof String)
                .map(a -> (String) a)
                .findFirst().orElse(null);
    }
}
