package com.yeogong.demo.performance.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "상세페이지 이미지 변경 요청 (추가/삭제를 따로 지정, 최대 5장)")
public class DetailImageUpdateRequest {

    @Schema(description = "추가할 상세페이지 이미지 CDN URL 목록",
            example = "[\"https://cdn.example.com/img/performance_detail_image/uuid.jpg\"]")
    private List<String> addImages;

    @Schema(description = "삭제할 상세페이지 이미지 CDN URL 목록")
    private List<String> deleteImages;

    public List<String> safeAddImages() {
        return addImages != null ? addImages : List.of();
    }

    public List<String> safeDeleteImages() {
        return deleteImages != null ? deleteImages : List.of();
    }
}
