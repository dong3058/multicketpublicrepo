package com.yeogong.demo.admin;

import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.admin.repository.SearchKeywordRepository;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;


@Component
@Order(2)  // GenreInitializer(기본 Order) 이후 실행
@RequiredArgsConstructor
public class SearchKeywordInitializer implements ApplicationRunner {

    private final SearchKeywordRepository searchKeywordRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        initGenre();
        initFree();
        initOversea();
        // 공개 검색어 조회는 SearchKeywordCacheService(L1)가 첫 조회 때 DB에서 채우므로 별도 적재가 필요 없다.
    }

    // GENRE: GenreType 영문 상수명 기준으로 저장 (PerformancePageRequest.genre가 영문 enum 값을 받음).
    // 대학로(DAEHAKRO)도 여기서 장르 키워드 하나로 들어간다(별도 대학로 키워드 타입 없음).
    // KOPIS 수집을 중단한 비수집 장르는 검색어로 만들지 않는다(CollectedGenrePolicy). 이미 DB에 있던 행은 지우지 않고
    // 공개 검색어 조회(SearchKeywordCacheService)와 관리자 조회/수정(AdminService)에서 걸러낸다.
    private void initGenre() {
        for (GenreType type : GenreType.values()) {
            if (CollectedGenrePolicy.isNonCollected(type)) {
                continue;
            }
            saveIfAbsent(KeywordType.GENRE, type.name());
        }
    }

    // FREE: KeywordType.FREE_LABEL("무료") 단일 키워드
    private void initFree() {
        saveIfAbsent(KeywordType.FREE, KeywordType.FREE_LABEL);
    }

    // OVERSEA: CountryTag 전체 영문 상수명 기준으로 저장 (FavoriteController.countryTag가 영문 enum 값을 받음)
    private void initOversea() {
        for (CountryTag tag : CountryTag.values()) {
            saveIfAbsent(KeywordType.OVERSEA, tag.name());
        }
    }

    // DB에 (keywordType, keyword) 조합이 없을 때만 INSERT (deleted 여부 무관)
    private void saveIfAbsent(KeywordType type, String keyword) {
        searchKeywordRepository.findByKeywordTypeAndKeyword(type, keyword)
                .orElseGet(() -> searchKeywordRepository.save(new SearchKeyword(type, keyword)));
    }
}
