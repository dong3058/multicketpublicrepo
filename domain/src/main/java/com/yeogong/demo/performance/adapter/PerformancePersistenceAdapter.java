package com.yeogong.demo.performance.adapter;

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
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import java.time.LocalDateTime;
import com.yeogong.demo.performance.dto.PerformanceDetailLiveRows;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link PerformancePort}의 JPA/QueryDSL 구현 — {@link PerformanceRepository}, {@link AdvancePerformanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class PerformancePersistenceAdapter implements PerformancePort {

    private final PerformanceRepository performanceRepository;
    private final AdvancePerformanceRepository advancePerformanceRepository;

    @Override
    public long countByMemberIdAndDeletedFalse(Long memberId) {
        return performanceRepository.countByMemberIdAndDeletedFalse(memberId);
    }

    @Override
    public Optional<Performance> findById(Long id) {
        return performanceRepository.findById(id);
    }

    @Override
    public List<PerformanceCreatorId> findCreatorIdsByIdIn(List<Long> ids) {
        return performanceRepository.findCreatorIdsByIdIn(ids);
    }

    @Override
    public List<Long> findIdsByMemberId(Long memberId) {
        return performanceRepository.findIdsByMemberId(memberId);
    }

    @Override
    public Optional<Long> findMemberIdByPerformanceId(Long id) {
        return performanceRepository.findMemberIdByPerformanceId(id);
    }

    @Override
    public Performance getReferenceById(Long id) {
        return performanceRepository.getReferenceById(id);
    }

    @Override
    public Performance save(Performance entity) {
        return performanceRepository.save(entity);
    }

    @Override
    public List<MainBannerPerformanceDto> findMainBannerCandidates(boolean creatorRegistered, LocalDateTime now, int limit) {
        return advancePerformanceRepository.findMainBannerCandidates(creatorRegistered, now, limit);
    }

    @Override
    public Performance findPerformanceById(Long id) {
        return advancePerformanceRepository.findPerformanceById(id);
    }

    @Override
    public CreatorPerformanceResponse getCreatorsPerformances(Long memberId, Long cursorId, CreatorPerformanceFilter filter, GenreType genre, LocalDateTime startDate, LocalDateTime endDate) {
        return advancePerformanceRepository.getCreatorsPerformances(memberId, cursorId, filter, genre, startDate, endDate);
    }

    @Override
    public List<PerformanceListDto> getDefaultRecommendPerformance() {
        return advancePerformanceRepository.getDefaultRecommendPerformance();
    }

    @Override
    public ImminentPerformanceResponse getImminentPerformances(Long cursorId, LocalDateTime cursorStartDate, Long memberId) {
        return advancePerformanceRepository.getImminentPerformances(cursorId, cursorStartDate, memberId);
    }

    @Override
    public ResponsePerformanceDto getPerformances(PerformancePageRequest req, Long memberId) {
        return advancePerformanceRepository.getPerformances(req, memberId);
    }

    @Override
    public List<PerformanceListDto> getRecommendPerformance(Member member) {
        return advancePerformanceRepository.getRecommendPerformance(member);
    }

    @Override
    public boolean isVisible(Long id) {
        return advancePerformanceRepository.isVisible(id);
    }

    @Override
    public Optional<PerformanceDetailLiveRows> findVisibleDetailLiveRows(Long id, Long memberId) {
        return advancePerformanceRepository.findVisibleDetailLiveRows(id, memberId);
    }

    @Override
    public CreatorPerformanceResponse searchByTitle(String title, Long cursorId) {
        return advancePerformanceRepository.searchByTitle(title, cursorId);
    }
}
