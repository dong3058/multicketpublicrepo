package com.yeogong.demo.userlog.metadata.search;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.yeogong.demo.userlog.MetaData;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@JsonTypeName("search")
public class SearchMetaData implements MetaData {

    private String keyword;
    private int resultCount;

    private SearchMetaData(String keyword, int resultCount) {
        this.keyword = keyword;
        this.resultCount = resultCount;
    }

    public static SearchMetaData of(String keyword, int resultCount) {
        return new SearchMetaData(keyword, resultCount);
    }
}
