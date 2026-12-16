package com.yeogong.demo.admin.adapter;

import com.yeogong.demo.admin.SearchKeyword;
import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.admin.port.SearchKeywordPort;
import com.yeogong.demo.admin.repository.SearchKeywordRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link SearchKeywordPort}의 JPA/QueryDSL 구현 — {@link SearchKeywordRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class SearchKeywordPersistenceAdapter implements SearchKeywordPort {

    private final SearchKeywordRepository searchKeywordRepository;

    @Override
    public List<SearchKeyword> findAllByDeletedFalse() {
        return searchKeywordRepository.findAllByDeletedFalse();
    }

    @Override
    public List<SearchKeyword> findAllByKeywordType(KeywordType keywordType) {
        return searchKeywordRepository.findAllByKeywordType(keywordType);
    }

    @Override
    public List<SearchKeyword> findByKeywordTypeAndDeletedFalse(KeywordType keywordType) {
        return searchKeywordRepository.findByKeywordTypeAndDeletedFalse(keywordType);
    }

    @Override
    public Optional<SearchKeyword> findByKeywordTypeAndKeyword(KeywordType keywordType, String keyword) {
        return searchKeywordRepository.findByKeywordTypeAndKeyword(keywordType, keyword);
    }

    @Override
    public SearchKeyword save(SearchKeyword entity) {
        return searchKeywordRepository.save(entity);
    }
}
