package com.yeogong.demo.performance.overseas.service;

import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.util.annotation.LogUserAction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class OverseaPerformanceService {

    private final OverseaPerformancePort overseaPerformancePort;

    @LogUserAction(actionType = ActionType.COUNTRY_TAB_CLICK, refType = RefType.PERFORMANCE)
    public OverseaResponseDto getPerformances(OverseaPageRequest request, Long memberId) {
        return overseaPerformancePort.getPerformances(request, memberId);
    }

    // 자동완성은 국내/해외를 통합해 PerformanceController.autoComplete() 하나로 제공한다.
    // (Redis autoCompleteDataIdx 인덱스 자체가 이미 국내·해외 데이터를 함께 담고 있었음 — AutoCompleteData.performanceType 참고)

    // 해외 공연 상세 조회(getDetail)는 제거됨 — 앱이 해외 공연 상세 화면을 두지 않기로 하면서
    // 목록/즐겨찾기 응답(OverseaPerformanceListDto/FavoriteItemDto)이 카드에 필요한 값을
    // (url/venueName/startDate/countryTag) 전부 직접 내려주므로 상세 조회 자체가 불필요해졌다.
    // OverseaPerformanceDetailDto도 함께 삭제했다.
}
