package com.yeogong.demo.kopisrest.entity;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 청크(최대 1000건) 단위 KOPIS 전송 결과 감사 로그 — 재시작 시 전송 재개 여부 판단은
 * {@link KopisOutboundItem#getStatus()}가 담당하므로, 이 테이블은 "언제·몇 번째 구간이·어떤 응답으로"
 * 처리됐는지를 조회/디버깅하기 위한 이력이다.
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "kopis_transmission_log")
public class KopisTransmissionLog extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KopisOutboundGubun gubun;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "from_cnt", nullable = false)
    private Integer fromCnt;

    @Column(name = "to_cnt", nullable = false)
    private Integer toCnt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KopisTransmissionStatus status;

    @Column(name = "status_code")
    private String statusCode;

    @Column(name = "status_msg", columnDefinition = "TEXT")
    private String statusMsg;

    @Column(name = "attempt_at", nullable = false)
    private LocalDateTime attemptAt;

    @Builder
    public KopisTransmissionLog(KopisOutboundGubun gubun, LocalDate targetDate, Integer fromCnt, Integer toCnt,
                                 KopisTransmissionStatus status, String statusCode, String statusMsg,
                                 LocalDateTime attemptAt) {
        this.gubun = gubun;
        this.targetDate = targetDate;
        this.fromCnt = fromCnt;
        this.toCnt = toCnt;
        this.status = status;
        this.statusCode = statusCode;
        this.statusMsg = statusMsg;
        this.attemptAt = attemptAt;
    }
}
