package com.yeogong.demo.creator.draft;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 공연 등록 폼 임시저장(draft). 등록 폼이 길어 이탈이 잦은데 기기 로컬(SharedPreferences)에만
 * 저장되어 기기를 바꾸면 사라지는 문제를 서버 저장으로 보완한다.
 *
 * <p>창작자 1명당 draft는 하나로 제한한다({@code memberId} unique) — "다음에 이어서 작성할 공연 하나"를
 * 가리키는 용도라 여러 개를 동시에 관리할 필요가 없다.</p>
 *
 * <p>{@code content}는 프론트가 보내는 JSON을 그대로 문자열로 저장한다 — 등록 폼 필드 스펙이 계속
 * 바뀌는 단계라 백엔드가 구조(엔티티 컬럼)를 강제하면 필드 하나 추가할 때마다 스키마 마이그레이션이
 * 필요해진다. 직렬화/역직렬화는 {@code PerformanceDraftService}가 {@code ObjectMapper}로 처리한다.</p>
 */
@Entity
@Getter
@NoArgsConstructor
public class PerformanceDraft extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false, unique = true)
    private Long memberId;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    @Builder
    public PerformanceDraft(Long memberId, String content) {
        this.memberId = memberId;
        this.content = content;
    }

    public void updateContent(String content) {
        this.content = content;
    }
}
