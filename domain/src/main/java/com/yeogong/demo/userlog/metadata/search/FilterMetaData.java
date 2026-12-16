package com.yeogong.demo.userlog.metadata.search;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.yeogong.demo.userlog.MetaData;
import com.yeogong.demo.performance.dto.Region;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@JsonTypeName("filter")
public class FilterMetaData implements MetaData {

    private String genre;
    private Region filterRegion;
    private LocalDateTime startDate;
    private Boolean isOpenRun;
    private Long price;
    private int resultCount;

    private FilterMetaData(String genre, Region filterRegion, LocalDateTime startDate,
                           Boolean isOpenRun, Long price, int resultCount) {
        this.genre = genre;
        this.filterRegion = filterRegion;
        this.startDate = startDate;
        this.isOpenRun = isOpenRun;
        this.price = price;
        this.resultCount = resultCount;
    }

    public static FilterMetaData of(String genre, Region filterRegion, LocalDateTime startDate,
                                    Boolean isOpenRun, Long price, int resultCount) {
        return new FilterMetaData(genre, filterRegion, startDate, isOpenRun, price, resultCount);
    }
}
