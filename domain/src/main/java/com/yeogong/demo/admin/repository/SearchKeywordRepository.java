package com.yeogong.demo.admin.repository;

import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.KeywordType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SearchKeywordRepository extends JpaRepository<SearchKeyword, Long> {

    List<SearchKeyword> findByKeywordTypeAndDeletedFalse(KeywordType keywordType);

    /** 전체 활성 키워드 목록 (PostConstruct 용) */
    List<SearchKeyword> findAllByDeletedFalse();

    /** 타입 + 키워드 값으로 단건 조회 (soft-delete 포함) — restore 여부 판단용 */
    Optional<SearchKeyword> findByKeywordTypeAndKeyword(KeywordType keywordType, String keyword);

    /** 전체 조회 (active/inactive 구분 없이) — 관리자 조회용 */
    List<SearchKeyword> findAllByKeywordType(KeywordType keywordType);
}
