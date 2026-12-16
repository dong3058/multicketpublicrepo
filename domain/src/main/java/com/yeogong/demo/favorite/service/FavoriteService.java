package com.yeogong.demo.favorite.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FavoriteService {

    private final FavoritePort favoritePort;
    private final PerformancePort performancePort;
    private final OverseaPerformancePort overseaPerformancePort;
    private final MemberService memberService;

    @Transactional
    public void addFavorite(Long refId, PerformanceType performanceType) {
        Member member = memberService.securityMemberRead();
        favoritePort.findByMember_IdAndRefIdAndPerformanceType(member.getId(), refId, performanceType)
                .ifPresentOrElse(
                        Favorite::restore,
                        () -> {
                            validateRefExists(refId, performanceType);
                            favoritePort.save(Favorite.builder()
                                    .member(member)
                                    .refId(refId)
                                    .performanceType(performanceType)
                                    .build());
                        }
                );
    }

    @Transactional
    public void deleteFavorite(Long refId, PerformanceType performanceType) {
        Member member = memberService.securityMemberRead();
        favoritePort.findByMember_IdAndRefIdAndPerformanceType(member.getId(), refId, performanceType)
                .ifPresent(Favorite::softDelete);
    }

    /**
     * performanceType으로 국내/해외를 먼저 나누고, 그 안에서만 필터를 적용한다 —
     * PERFORMANCE는 genre·region(둘 다 선택), OVERSEA는 countryTag(선택) 하나만 받는다.
     */
    @Transactional(readOnly = true)
    public FavoriteCursorResponse getMyFavorites(PerformanceType performanceType, GenreType genre,
                                                  Region region, CountryTag countryTag, Long cursorId) {
        Member member = memberService.securityMemberRead();
        return switch (performanceType) {
            case PERFORMANCE -> favoritePort.getFavoritesForPerformance(member.getId(), genre, region, cursorId);
            case OVERSEA -> favoritePort.getFavoritesForOversea(member.getId(), countryTag, cursorId);
        };
    }

    /** findPerformanceById/findById가 못 찾으면 예외를 던지므로, 존재 검증은 호출 자체로 충분하다. */
    private void validateRefExists(Long refId, PerformanceType performanceType) {
        switch (performanceType) {
            case PERFORMANCE -> performancePort.findPerformanceById(refId);
            case OVERSEA -> overseaPerformancePort.findById(refId)
                    .orElseThrow(() -> new ResourceNotFoundException("없는 해외 공연입니다"));
        }
    }
}
