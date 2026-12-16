package com.yeogong.demo.consent;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

// 회원 하나·타입 하나에 대한 "현재 동의 상태" 하나만 갖는 행이다(member_id, type에 유니크
// 제약 — append-only 이력이 아니다). 회원이 다시 동의/철회할 때는 이 행을 그대로 update()하고,
// 관리자가 약관 문서를 새로 등록했을 때의 일괄 초기화도 이 행을 UPDATE한다
// (MemberConsentRepository.resetAgreedByType 참고) — 그래서 "이력"은 이 테이블이 아니라
// ConsentDocument(문서 자체의 버전 변천)가 담당한다.
//
// agreedAt은 BaseTime.updateDate와 다르다 — updateDate는 이 행이 마지막으로 바뀐 시각(관리자의
// 일괄 초기화도 포함)인 반면, agreedAt은 회원이 "실제로 동의(agreed=true)"한 마지막 시각만 갱신되고
// 그 이후 철회(agreed=false)되어도 그대로 남는다 — "언제 동의했었는지"의 단서 데이터이기 때문이다.
// 즉 agreed=false인데 agreedAt이 채워져 있는 상태(과거에 동의했다가 철회/무효화된 상태)가
// 정상적으로 존재할 수 있다.
@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"member_id", "type"}))
@Getter
@NoArgsConstructor
public class MemberConsent extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConsentType type;

    private boolean agreed;

    // 회원이 마지막으로 연결된 대상 문서. ConsentDocument는 절대 하드 삭제되지 않으므로
    // (deleted=true로만 보존) 이 FK는 항상 유효하게 조회 가능하다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_id", nullable = false)
    private ConsentDocument document;

    // agreed=true로 실제 동의한 마지막 시각. 한 번도 동의한 적 없으면 null.
    private LocalDateTime agreedAt;

    public MemberConsent(Member member, ConsentType type, boolean agreed, ConsentDocument document) {
        this.member = member;
        this.type = type;
        this.document = document;
        applyConsent(agreed, document);
    }

    /**
     * 회원 본인의 동의/철회 제출 — agreed=true로 전환될 때만 agreedAt을 지금 시각으로 갱신한다.
     * 관리자가 약관 문서를 새로 등록해 이전 버전을 폐기했을 때의 일괄 초기화는 이 메서드를 거치지
     * 않는다 — 회원이 지금 다시 동의한 게 아니므로 agreedAt을 건드리면 안 되는데,
     * {@link MemberConsentRepository#resetAgreedByType}이 벌크 UPDATE 쿼리로 document/agreed만
     * 바꾸고 agreed_at 컬럼은 SET 절에서 아예 제외한다.
     */
    public void applyConsent(boolean agreed, ConsentDocument document) {
        this.agreed = agreed;
        this.document = document;
        if (agreed) {
            this.agreedAt = LocalDateTime.now();
        }
    }
}
