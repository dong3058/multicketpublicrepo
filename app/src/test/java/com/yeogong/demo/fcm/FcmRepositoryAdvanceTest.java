package com.yeogong.demo.fcm;

import com.yeogong.demo.fcm.FcmToken;
import com.yeogong.demo.fcm.repository.FcmRepository;
import com.yeogong.demo.fcm.repository.FcmRepositoryAdvance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FCM 토큰 세션 연동(docs/FCM_TOKEN_SESSION_DEV.md) — {@code fcm_token}이 token 하나당 행 하나만
 * 갖는 순수 장부로 바뀌면서, {@link FcmRepositoryAdvance#recordAcquisition}이 upsert(있으면 갱신,
 * 없으면 생성)로 동작하고 ownershipTransferred 플래그에 따라 ownershipTransferredAt만 선택적으로
 * 갱신하는지를 실제 Postgres로 검증한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(FcmRepositoryAdvance.class)
@ActiveProfiles("test")
@DisplayName("FcmRepositoryAdvance — fcm_token 장부 upsert 검증")
class FcmRepositoryAdvanceTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private FcmRepositoryAdvance fcmRepositoryAdvance;

    @Autowired
    private FcmRepository fcmRepository;

    @Test
    @DisplayName("처음 보는 token이면 새 행을 만들고 lastAcquiredAt만 채운다(ownershipTransferredAt은 null)")
    void recordAcquisition_newToken_createsRowWithoutTransfer() {
        fcmRepositoryAdvance.recordAcquisition("token-new", false);
        em.flush();
        em.clear();

        Optional<FcmToken> found = fcmRepository.findByToken("token-new");
        assertThat(found).isPresent();
        assertThat(found.get().getLastAcquiredAt()).isNotNull();
        assertThat(found.get().getOwnershipTransferredAt()).isNull();
    }

    @Test
    @DisplayName("이미 있는 token을 같은 소유자가 재등록하면(ownershipTransferred=false) lastAcquiredAt만 갱신된다")
    void recordAcquisition_reRegisterSameOwner_updatesOnlyLastAcquired() {
        fcmRepositoryAdvance.recordAcquisition("token-reuse", true);
        em.flush();
        em.clear();
        LocalDateTime firstTransferredAt = fcmRepository.findByToken("token-reuse").orElseThrow().getOwnershipTransferredAt();

        fcmRepositoryAdvance.recordAcquisition("token-reuse", false);
        em.flush();
        em.clear();

        FcmToken updated = fcmRepository.findByToken("token-reuse").orElseThrow();
        assertThat(updated.getLastAcquiredAt()).isNotNull();
        assertThat(updated.getOwnershipTransferredAt()).isEqualTo(firstTransferredAt);
    }

    @Test
    @DisplayName("소유권이 이전되면(ownershipTransferred=true) ownershipTransferredAt이 새로 갱신된다")
    void recordAcquisition_ownershipTransferred_updatesTransferredAt() {
        fcmRepositoryAdvance.recordAcquisition("token-transfer", false);
        em.flush();
        em.clear();
        assertThat(fcmRepository.findByToken("token-transfer").orElseThrow().getOwnershipTransferredAt()).isNull();

        fcmRepositoryAdvance.recordAcquisition("token-transfer", true);
        em.flush();
        em.clear();

        assertThat(fcmRepository.findByToken("token-transfer").orElseThrow().getOwnershipTransferredAt()).isNotNull();
    }

    @Test
    @DisplayName("같은 token으로 반복 등록해도 행은 항상 1개다(insert-always였던 구 설계와 다름)")
    void recordAcquisition_repeatedCalls_neverDuplicatesRow() {
        fcmRepositoryAdvance.recordAcquisition("token-single", false);
        fcmRepositoryAdvance.recordAcquisition("token-single", false);
        fcmRepositoryAdvance.recordAcquisition("token-single", true);
        em.flush();
        em.clear();

        long count = fcmRepository.findAll().stream().filter(t -> "token-single".equals(t.getToken())).count();
        assertThat(count).isEqualTo(1);
    }
}
