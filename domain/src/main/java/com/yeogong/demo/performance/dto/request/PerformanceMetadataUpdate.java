package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.performance.dto.Region;

import java.util.List;

/**
 * 공연 수정 요청 중 시즌과 무관한 메타데이터 부분의 공통 모양. v1({@link PerformanceUpdateRequest})과
 * v2({@link PerformanceUpdateRequestV2})는 티켓 값 형식만 다르고 메타데이터 필드는 같아서, 메타데이터 반영 로직
 * ({@code PerformanceUpdateService})이 이 인터페이스 하나로 두 요청을 받는다.
 */
public interface PerformanceMetadataUpdate {

    String getTitle();

    String getVenueName();

    GenreUpdateRequest getGenreUpdate();

    Region getRegion();

    Boolean getIsOpenRun();

    String getRunTime();

    Integer getAgeLimit();

    String getSynopsis();

    boolean isPosterChanged();

    String getPosterImageUrl();

    DetailImageUpdateRequest getDetailImageUpdate();

    List<CrewUpdateRequest> getCrews();

    Integer getLimitTime();

    String getInquiryContent();

    String getOrganizer();

    String getPrecautions();

    Integer getMaxReservationPerPerson();

    Boolean getKopisSendEnabled();

    String getPrfOriginator();

    Boolean getSingleSale();

    String getAwards();
}
