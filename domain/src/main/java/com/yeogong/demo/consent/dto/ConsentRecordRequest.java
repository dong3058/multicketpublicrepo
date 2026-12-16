package com.yeogong.demo.consent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "약관 동의 이력 기록 요청")
public class ConsentRecordRequest {

    @NotEmpty
    @Valid
    @Schema(description = "약관 동의 항목 목록")
    private List<ConsentItemRequest> consents;
}
