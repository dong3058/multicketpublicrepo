package com.yeogong.demo.consent.dto;

import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// task.md 추가 지시(2차) 1번 — 회원·타입별 "현재 상태" 하나를 나타낸다(더 이상 이력 목록의 한
// 행이 아니다). agreedAt은 agreed=true로 실제 동의했던 마지막 시각이라, agreed=false인데
// agreedAt이 채워져 있는 것(과거에 동의했다가 철회/무효화됨)이 정상 상태다.
@Getter
@Schema(description = "회원의 약관 타입별 현재 동의 상태 하나")
public class ConsentHistoryItem {

    @Schema(description = "약관 타입", example = "MARKETING")
    private final ConsentType type;

    @Schema(description = "현재 동의 여부", example = "true")
    private final boolean agreed;

    @Schema(description = "연결된 약관 문서 ID (관리자가 문서를 교체하면 자동으로 최신 문서로 갱신됨)", example = "1")
    private final Long documentId;

    @Schema(description = "연결된 약관 문서의 버전", example = "1.2")
    private final BigDecimal documentVersion;

    @Schema(description = "마지막으로 실제 동의(agreed=true)한 시각. 한 번도 동의한 적 없으면 null " +
            "— agreed=false여도 과거 동의 이력이 있으면 채워져 있을 수 있음", example = "2026-01-01T12:00:00")
    private final LocalDateTime agreedAt;

    public ConsentHistoryItem(ConsentType type, boolean agreed, Long documentId, BigDecimal documentVersion,
                               LocalDateTime agreedAt) {
        this.type = type;
        this.agreed = agreed;
        this.documentId = documentId;
        this.documentVersion = documentVersion;
        this.agreedAt = agreedAt;
    }

    public static ConsentHistoryItem from(MemberConsent consent) {
        return new ConsentHistoryItem(consent.getType(), consent.isAgreed(),
                consent.getDocument().getId(), consent.getDocument().getVersion(), consent.getAgreedAt());
    }
}
