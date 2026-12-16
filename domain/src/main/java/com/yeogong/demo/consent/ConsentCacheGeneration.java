package com.yeogong.demo.consent;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 회원 정보 Redis 캐시(member-info-key-*) 무효화 범위를 세대별로 좁히기 위한 append-only 카운터 —
// ConsentDocumentService.register()가 호출될 때마다(약관 문서 등록/교체 시) 새 행을 INSERT만 한다.
// 이 id 자체가 "세대 번호"이고, 이 클래스에는 상태를 바꾸는 메서드가 없다 — append-only를
// 코드로도 보장한다. RedisUserInfoService.rotateMemberInfoGeneration 참고.
@Entity
@Getter
@NoArgsConstructor
public class ConsentCacheGeneration extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long consentDocumentId;

    public ConsentCacheGeneration(ConsentDocument document) {
        this.consentDocumentId = document.getId();
    }
}
