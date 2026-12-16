package com.yeogong.demo.admin.port;

import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.KeywordType;
import java.util.List;
import java.util.Optional;

/** admin 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.admin.adapter.SearchKeywordPersistenceAdapter}가 맡는다. */
public interface SearchKeywordPort {

    List<SearchKeyword> findAllByDeletedFalse();

    List<SearchKeyword> findAllByKeywordType(KeywordType keywordType);

    List<SearchKeyword> findByKeywordTypeAndDeletedFalse(KeywordType keywordType);

    Optional<SearchKeyword> findByKeywordTypeAndKeyword(KeywordType keywordType, String keyword);

    SearchKeyword save(SearchKeyword entity);
}
