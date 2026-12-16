package com.yeogong.demo.banner;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

// 홈 하단 배너 캐러셀용 노출 배너. Notice와 마찬가지로 관리자가 CRUD하고, 공개
// API(GET /banner)는 exposureStartDate~exposureEndDate에 현재 시각이 걸리는 것만 반환한다.
// imageUrl은 S3RefType.BANNER_IMAGE로 presign 발급받은 CDN URL을 그대로 저장한다(다른 도메인의
// posterUrl 등과 동일하게 S3File FK가 아니라 문자열로 저장 — S3Service.deleteS3File이 CDN URL에서
// key를 추출해 연동한다).
//
// 관리자가 지정하는 별도 노출 순서(displayOrder) 필드는 두지 않는다. 정렬 기준은 노출 종료
// 일시(exposureEndDate) 오름차순 하나로 고정한다 — "곧 끝나는 배너일수록 우선순위가 높다"는
// 의미로, 관리자가 매번 순번을 직접 관리할 필요가 없다.
@Entity
@Getter
@NoArgsConstructor
public class Banner extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String imageUrl;

    private String linkUrl;

    // 사용자 추가 지시 — 등록 시에는 필수(BannerCreateRequest에 @NotBlank), 수정 시에는 null을
    // "변경 없음"으로 취급해 기존 값을 유지한다(update() 참고). 컬럼 자체는 nullable로 둔다 — title/
    // content 필드가 없던 시절(마이그레이션 083 이전)에 등록된 기존 배너가 여전히 null일 수 있다.
    private String title;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(nullable = false)
    private LocalDateTime exposureStartDate;

    @Column(nullable = false)
    private LocalDateTime exposureEndDate;

    // 관리자가 배너를 "즉시 내리는" 행위는 하드 삭제가 아니라 soft delete로 처리한다. true인
    // 배너는 관리자 목록/공개 목록 양쪽에서 제외된다.
    @Column(nullable = false)
    private boolean deleted = false;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "writer_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member writer;

    public Banner(Member writer, String imageUrl, String linkUrl, LocalDateTime exposureStartDate,
                  LocalDateTime exposureEndDate, String title, String content) {
        this.writer = writer;
        this.imageUrl = imageUrl;
        this.linkUrl = linkUrl;
        this.exposureStartDate = exposureStartDate;
        this.exposureEndDate = exposureEndDate;
        this.title = title;
        this.content = content;
    }

    /**
     * imageUrl/linkUrl/노출기간은 기존과 동일하게 전량 교체다(null을 보내면 그 값도 null로 덮어씀).
     * title/content만 예외 — null이면 "변경 없음"으로 보고 기존 값을 그대로 둔다(사용자 추가 지시).
     * 실제로 지우고 싶으면 빈 문자열("")을 보내야 한다.
     */
    public void update(String imageUrl, String linkUrl, LocalDateTime exposureStartDate,
                        LocalDateTime exposureEndDate, String title, String content) {
        this.imageUrl = imageUrl;
        this.linkUrl = linkUrl;
        this.exposureStartDate = exposureStartDate;
        this.exposureEndDate = exposureEndDate;
        if (title != null) this.title = title;
        if (content != null) this.content = content;
    }

    public void markDeleted() {
        this.deleted = true;
    }
}
