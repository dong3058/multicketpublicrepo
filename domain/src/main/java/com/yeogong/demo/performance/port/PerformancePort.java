package com.yeogong.demo.performance.port;

import com.yeogong.demo.creator.CreatorPerformanceFilter;
import com.yeogong.demo.creator.dto.CreatorPerformanceResponse;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.PerformanceCreatorId;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import java.time.LocalDateTime;
import com.yeogong.demo.performance.dto.PerformanceDetailLiveRows;
import java.util.List;
import java.util.Optional;

/** performance 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.performance.adapter.PerformancePersistenceAdapter}가 맡는다. */
public interface PerformancePort {

    long countByMemberIdAndDeletedFalse(Long memberId);

    Optional<Performance> findById(Long id);

    List<PerformanceCreatorId> findCreatorIdsByIdIn(List<Long> ids);

    List<Long> findIdsByMemberId(Long memberId);

    Optional<Long> findMemberIdByPerformanceId(Long id);

    Performance getReferenceById(Long id);

    Performance save(Performance entity);

    List<MainBannerPerformanceDto> findMainBannerCandidates(boolean creatorRegistered, LocalDateTime now, int limit);

    Performance findPerformanceById(Long id);

    CreatorPerformanceResponse getCreatorsPerformances(Long memberId, Long cursorId, CreatorPerformanceFilter filter, GenreType genre, LocalDateTime startDate, LocalDateTime endDate);

    List<PerformanceListDto> getDefaultRecommendPerformance();

    ImminentPerformanceResponse getImminentPerformances(Long cursorId, LocalDateTime cursorStartDate, Long memberId);

    ResponsePerformanceDto getPerformances(PerformancePageRequest req, Long memberId);

    List<PerformanceListDto> getRecommendPerformance(Member member);

    boolean isVisible(Long id);

    Optional<PerformanceDetailLiveRows> findVisibleDetailLiveRows(Long id, Long memberId);

    CreatorPerformanceResponse searchByTitle(String title, Long cursorId);
}
