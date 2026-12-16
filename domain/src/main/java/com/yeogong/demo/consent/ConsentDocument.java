package com.yeogong.demo.consent;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

// 약관 "본문"을 회원의 동의 여부(MemberConsent)와 분리한 엔티티. 등록·수정을 하나의 "등록"
// 프로세스로 합쳤다(ConsentDocumentService.register() 참고) — 어차피 append-only라 "수정"이라는
// 별도 개념이 필요 없다. 새로 등록하면 같은 타입의 기존 행은 deleted=true로 되돌아가고, version은
// 같은 타입의 직전 버전 + 0.1로 서버가 자동 계산한다(최초 등록은 1.0). 타입(ConsentType)별로
// deleted=false인 행이 항상 정확히 하나만 "현재 버전"이다.
@Entity
@Getter
@NoArgsConstructor
public class ConsentDocument extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConsentType type;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    // 문자열이 아니라 숫자로 관리한다 — 서버가 등록 시점에 "같은 타입의 직전 버전 + 0.1"으로
    // 자동 계산해 채우므로, 관리자가 직접 입력하지 않는다.
    @Column(nullable = false, precision = 6, scale = 1)
    private BigDecimal version;

    @Column(nullable = false)
    private boolean deleted = false;

    public ConsentDocument(ConsentType type, String content, BigDecimal version) {
        this.type = type;
        this.content = content;
        this.version = version;
    }

    public void markDeleted() {
        this.deleted = true;
    }
}
