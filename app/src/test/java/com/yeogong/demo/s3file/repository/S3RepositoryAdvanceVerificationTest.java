package com.yeogong.demo.s3file.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.domain.entitiy.S3File;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 이미지 워커의 검증 결과 기록 쿼리({@link S3RepositoryAdvance#markVerified}, {@link S3RepositoryAdvance#markVerificationFailed})를
 * 실제 Postgres로 확인한다 — 대상 key 한 행만 바뀌는지, 성공/실패가 서로의 플래그·사유를 덮어쓰는지, 같은 결과를 다시 써도
 * 값이 그대로인지.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, S3RepositoryAdvance.class})
// 기본 프로파일(dev)로 뜨면 application-dev.yaml의 기본값 없는 환경변수 플레이스홀더가 CI에서 풀리지 않는다.
@ActiveProfiles("test")
@DisplayName("S3RepositoryAdvance — 업로드 검증 결과(markVerified / markVerificationFailed) 기록")
class S3RepositoryAdvanceVerificationTest {

    @Autowired private TestEntityManager em;
    @Autowired private S3RepositoryAdvance s3RepositoryAdvance;

    private String targetKey;
    private String otherKey;

    @BeforeEach
    void setUp() {
        targetKey = "img/performance_poster/" + UUID.randomUUID() + ".png";
        otherKey = "img/performance_poster/" + UUID.randomUUID() + ".png";
        em.persist(S3File.builder().key(targetKey).refType(S3RefType.PERFORMANCE_POSTER).build());
        em.persist(S3File.builder().key(otherKey).refType(S3RefType.PERFORMANCE_POSTER).build());
        em.flush();
        em.clear();
    }

    private S3File reload(String key) {
        em.flush();
        em.clear();
        return em.getEntityManager()
                .createQuery("select f from S3File f where f.key = :key", S3File.class)
                .setParameter("key", key)
                .getSingleResult();
    }

    @Test
    @DisplayName("새로 등록된 행은 isUpdated=false, verificationFailed=false, 사유 null로 시작한다")
    void newRow_defaults() {
        S3File file = reload(targetKey);

        assertThat(file.isUpdated()).isFalse();
        assertThat(file.isVerificationFailed()).isFalse();
        assertThat(file.getVerificationFailureReason()).isNull();
    }

    @Test
    @DisplayName("markVerified는 대상 key 한 행만 isUpdated=true로 바꾸고 1을 돌려준다")
    void markVerified_updatesOnlyTarget() {
        int updated = s3RepositoryAdvance.markVerified(targetKey);

        assertThat(updated).isEqualTo(1);
        S3File target = reload(targetKey);
        assertThat(target.isUpdated()).isTrue();
        assertThat(target.isVerificationFailed()).isFalse();
        assertThat(target.getVerificationFailureReason()).isNull();
        assertThat(reload(otherKey).isUpdated()).isFalse();
    }

    @Test
    @DisplayName("markVerificationFailed는 대상 행에 실패 플래그와 사유를 남기고 isUpdated=false로 둔다")
    void markVerificationFailed_recordsReason() {
        int updated = s3RepositoryAdvance.markVerificationFailed(targetKey, "손상된 이미지 파일입니다");

        assertThat(updated).isEqualTo(1);
        S3File target = reload(targetKey);
        assertThat(target.isUpdated()).isFalse();
        assertThat(target.isVerificationFailed()).isTrue();
        assertThat(target.getVerificationFailureReason()).isEqualTo("손상된 이미지 파일입니다");
        S3File other = reload(otherKey);
        assertThat(other.isVerificationFailed()).isFalse();
        assertThat(other.getVerificationFailureReason()).isNull();
    }

    @Test
    @DisplayName("실패로 기록된 행을 markVerified하면 실패 플래그와 사유가 지워진다")
    void markVerified_afterFailure_clearsFailure() {
        s3RepositoryAdvance.markVerificationFailed(targetKey, "지원하지 않는 파일 형식입니다");

        s3RepositoryAdvance.markVerified(targetKey);

        S3File target = reload(targetKey);
        assertThat(target.isUpdated()).isTrue();
        assertThat(target.isVerificationFailed()).isFalse();
        assertThat(target.getVerificationFailureReason()).isNull();
    }

    @Test
    @DisplayName("성공으로 기록된 행을 markVerificationFailed하면 isUpdated가 false로 돌아간다")
    void markVerificationFailed_afterVerified_resetsUpdated() {
        s3RepositoryAdvance.markVerified(targetKey);

        s3RepositoryAdvance.markVerificationFailed(targetKey, "해상도가 너무 큽니다");

        S3File target = reload(targetKey);
        assertThat(target.isUpdated()).isFalse();
        assertThat(target.isVerificationFailed()).isTrue();
        assertThat(target.getVerificationFailureReason()).isEqualTo("해상도가 너무 큽니다");
    }

    @Test
    @DisplayName("같은 검증 결과를 다시 써도(중복 전달) 값이 그대로다")
    void markVerified_twice_idempotent() {
        s3RepositoryAdvance.markVerified(targetKey);
        int second = s3RepositoryAdvance.markVerified(targetKey);

        assertThat(second).isEqualTo(1);
        S3File target = reload(targetKey);
        assertThat(target.isUpdated()).isTrue();
        assertThat(target.isVerificationFailed()).isFalse();
    }

    @Test
    @DisplayName("s3_file 행이 없는 key는 0건을 돌려준다")
    void unknownKey_returnsZero() {
        String unknown = "img/performance_poster/" + UUID.randomUUID() + ".png";

        assertThat(s3RepositoryAdvance.markVerified(unknown)).isZero();
        assertThat(s3RepositoryAdvance.markVerificationFailed(unknown, "사유")).isZero();
    }

    @Test
    @DisplayName("긴 실패 사유도 TEXT 컬럼에 잘리지 않고 저장된다")
    void longReason_storedWhole() {
        String reason = "가".repeat(1_000);

        s3RepositoryAdvance.markVerificationFailed(targetKey, reason);

        assertThat(reload(targetKey).getVerificationFailureReason()).isEqualTo(reason);
    }
}
