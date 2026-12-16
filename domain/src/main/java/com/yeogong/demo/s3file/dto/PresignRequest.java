package com.yeogong.demo.s3file.dto;

import com.yeogong.demo.s3file.domain.S3RefType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.web.multipart.MultipartFile;

// @ModelAttribute(multipart/form-data) 바인딩은 JSON(Jackson)과 달리 필드 직접 주입을 하지 않고
// setter로만 값을 넣는다 — @Setter가 없으면 요청에 값이 있어도 file/s3RefType이 전부 null로 남는다.
@Getter
@Setter
@NoArgsConstructor
@Schema(description = "S3 Presigned URL 발급 요청")
public class PresignRequest {

    @NotNull
    @Schema(description = "서버 검증용 이미지 파일. 매직바이트/5MB 용량을 검증한 뒤 " +
            "실제 업로드는 이 파일이 아니라 발급된 presignUrl로 클라이언트가 직접 PUT한다.")
    private MultipartFile file;

    @NotNull
    @Schema(description = "업로드 대상 유형 (PERFORMANCE_POSTER / CREW_PROFILE / MEMBER_PROFILE)")
    private S3RefType s3RefType;
}
