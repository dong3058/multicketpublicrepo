package com.yeogong.demo.s3file.domain.entitiy;

import com.yeogong.demo.s3file.domain.S3RefType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("S3File — deleted 플래그는 항상 true로 SET되어 멱등하다")
class S3FileTest {

    @Test
    @DisplayName("markDeleted를 여러 번 호출해도 deleted는 계속 true")
    void markDeleted_isIdempotent() {
        S3File s3File = S3File.builder()
                .key("img/performance_poster/uuid.jpg")
                .refType(S3RefType.PERFORMANCE_POSTER)
                .build();

        s3File.markDeleted();
        s3File.markDeleted();
        s3File.markDeleted();

        assertThat(s3File.isDeleted()).isTrue();
    }
}
