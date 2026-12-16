package com.yeogong.demo.keyword;

/**
 * 관리자가 검색어(SearchKeyword)를 바꿨음을 알리는 애플리케이션 이벤트 — {@code AdminService.updateSearchKeyword()}가
 * 트랜잭션 안에서 발행하고, {@link SearchKeywordCacheService}가 커밋 이후 L1 캐시를 비운다. 메모리 안에서만
 * 전달되며 페이로드는 없다(캐시 엔트리가 하나뿐).
 */
public record SearchKeywordChangedEvent() {
}
