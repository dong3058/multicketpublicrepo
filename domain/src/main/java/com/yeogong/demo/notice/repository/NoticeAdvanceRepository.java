package com.yeogong.demo.notice.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.QNotice;
import com.yeogong.demo.notice.dto.NoticeListDto;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.dto.NoticeResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 관리자 공고 목록 조회 — {@code ReportAdvanceRepository}와 동일하게 커서(id 내림차순) 기반으로
 * 11건을 조회해 10건 초과 여부로 hasNext를 판단한다.
 */
@RequiredArgsConstructor
@Repository
public class NoticeAdvanceRepository {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory jpaQueryFactory;

    private static final QNotice notice = QNotice.notice;
    private static final QMember writer = QMember.member;

    public NoticeListResponse getList(NoticeListRequest request) {
        BooleanBuilder builder = buildFilter(request);

        List<Notice> notices = jpaQueryFactory
                .select(notice)
                .from(notice)
                .leftJoin(notice.writer, writer).fetchJoin()
                .where(builder)
                .orderBy(notice.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = notices.size() > PAGE_SIZE;
        List<NoticeListDto> data = (hasNext ? notices.subList(0, PAGE_SIZE) : notices)
                .stream()
                .map(NoticeListDto::from)
                .toList();

        return new NoticeListResponse(data, hasNext, request.getType(), request.getExpireDate());
    }

    private BooleanBuilder buildFilter(NoticeListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(notice.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId()));

        if (request.getType() != null) {
            builder.and(notice.type.eq(request.getType()));
        }
        if (request.getExpireDate() != null) {
            // 날짜만 받으므로 그 하루 전체를 포함하도록 범위로 비교한다
            // (ReportAdvanceRepository의 createDate 필터와 동일한 하루-범위 패턴).
            builder.and(notice.expireDate.goe(request.getExpireDate().atStartOfDay())
                    .and(notice.expireDate.lt(request.getExpireDate().plusDays(1).atStartOfDay())));
        }
        return builder;
    }

    // 일반 화면(비관리자)용 공고 목록 조회. 작성자 fetch join이 없고(공개 응답에 작성자 정보를
    // 담지 않음) 만료 여부와 무관하게 전체 이력을 최신순으로 보여준다 — 공지사항 게시판이 과거
    // 공지도 다시 볼 수 있는 아카이브 역할을 겸한다.
    public NoticePublicListResponse getPublicList(NoticePublicListRequest request) {
        List<Notice> notices = jpaQueryFactory
                .select(notice)
                .from(notice)
                .where(notice.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE
                        : request.getCursorId()).and(notice.memberType.eq(MemberType.AUDIENCE)))
                .orderBy(notice.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = notices.size() > PAGE_SIZE;
        List<NoticeResponse> data = (hasNext ? notices.subList(0, PAGE_SIZE) : notices)
                .stream()
                .map(NoticeResponse::from)
                .toList();

        return new NoticePublicListResponse(data, hasNext);
    }

    // MaintenanceCacheService(점검 로컬 캐시)가 쓰는 조회. targetPlatforms(리스트, @ElementCollection)에
    // 해당 OS가 포함돼 있고 아직 끝나지 않은(expireDate >= now) MAINTENANCE 공고 중 시작이 가장 이른 1건 —
    // 진행 중인 점검이 있으면 그것(시작이 now 이전이라 가장 이르다), 없으면 다음에 시작할 점검이다.
    // 시작 전인 점검까지 가져와야 캐시가 그 시작 시각에 맞춰 만료돼 차단이 늦지 않는다.
    public Optional<Notice> findCurrentOrUpcomingMaintenance(DeviceType targetOs, LocalDateTime now) {
        Notice result = jpaQueryFactory
                .select(notice)
                .from(notice)
                .where(notice.type.eq(NoticeType.MAINTENANCE)
                        .and(notice.targetPlatforms.contains(targetOs))
                        .and(notice.expireDate.goe(now)))
                .orderBy(notice.maintenanceStartDate.asc())
                .limit(1)
                .fetchOne();
        return Optional.ofNullable(result);
    }
}
