package com.yeogong.demo.userlog;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.yeogong.demo.userlog.metadata.performance.PerformanceViewMetaData;
import com.yeogong.demo.userlog.metadata.overseas.CountryTabClickMetaData;
import com.yeogong.demo.userlog.metadata.search.FilterMetaData;
import com.yeogong.demo.userlog.metadata.search.SearchMetaData;

// GlobalPerformanceClickMetaData("global_performance_click")는 해외 공연 상세 조회 제거와 함께
// 삭제됨 — 그 액션을 남기던 GET /api/overseas/performances/{id} 자체가 없어져 더 이상 생기지 않는
// 타입이라, 과거에 이미 적재된 user_log row가 있다면 이 타입으로 역직렬화를 시도할 때만 실패한다.
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = SearchMetaData.class,          name = "search"),
        @JsonSubTypes.Type(value = FilterMetaData.class,          name = "filter"),
        @JsonSubTypes.Type(value = PerformanceViewMetaData.class, name = "performance_view"),
        @JsonSubTypes.Type(value = CountryTabClickMetaData.class, name = "country_tab_click"),
})
public interface MetaData {
}
