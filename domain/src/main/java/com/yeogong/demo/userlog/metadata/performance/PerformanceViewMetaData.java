package com.yeogong.demo.userlog.metadata.performance;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.yeogong.demo.userlog.MetaData;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetailV2;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@JsonTypeName("performance_view")
public class PerformanceViewMetaData implements MetaData {

    private List<GenreType> performanceGenres;
    private Long price;
    // 사용자 확인 결과 — Area는 Performance/KOPIS 원본 데이터 보존용으로만 쓰고, 그 외 소비처(로그
    // 분석 등)는 Region을 쓰기로 했다. 이 필드는 JSON(meta_data 컬럼)으로 직렬화되는 값이라
    // DB 마이그레이션 대상은 아니다. v1 PerformanceDetail은 area를 들고 있어 Region.from(area)로
    // 변환하고, v2 PerformanceDetailV2는 이미 region을 들고 있어 그대로 옮겨 담는다
    // (api-versioning 스킬 참고).
    private Region performanceRegion;
    private String fromScreen;

    private PerformanceViewMetaData(List<GenreType> performanceGenres, Long price,
                                    Region performanceRegion, String fromScreen) {
        this.performanceGenres = performanceGenres;
        this.price = price;
        this.performanceRegion = performanceRegion;
        this.fromScreen = fromScreen;
    }

    public static PerformanceViewMetaData of(PerformanceDetail detail, String fromScreen) {
        return new PerformanceViewMetaData(
                detail.getGenres(), detail.getPrice(), Region.from(detail.getArea()), fromScreen);
    }

    public static PerformanceViewMetaData of(PerformanceDetailV2 detail, String fromScreen) {
        return new PerformanceViewMetaData(
                detail.getGenres(), detail.getPrice(), detail.getRegion(), fromScreen);
    }
}
