package com.yeogong.demo.keyword;

import com.yeogong.demo.admin.dto.KeywordType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SearchKeywordService {

    private final SearchKeywordCacheService searchKeywordCacheService;

    public Map<KeywordType, List<String>> getAllKeywords() {
        return searchKeywordCacheService.getAllKeywords();
    }
}
