package com.yeogong.demo.banner.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "홈 배너 목록 조회 응답")
public class BannerListResponse {

    @Schema(description = "배너 목록 (displayOrder 오름차순)", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<BannerResponse> data;

    public BannerListResponse(List<BannerResponse> data) {
        this.data = data;
    }
}
