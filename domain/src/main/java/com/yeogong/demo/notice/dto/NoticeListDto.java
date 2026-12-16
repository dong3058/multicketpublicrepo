package com.yeogong.demo.notice.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

// task.md 4번 — 관리자 공고 목록 항목. 작성자 id/email을 포함한다(공개 API인 NoticeResponse에는 없음).
@Getter
@Schema(description = "공고 목록 항목")
public class NoticeListDto {

    @Schema(description = "공고 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "공고 타입")
    private final NoticeType type;
    @Schema(description = "공고 제목")
    private final String title;
    @Schema(description = "작성자(관리자) ID. 마이그레이션 이전 공고는 null")
    private final Long writerId;
    @Schema(description = "작성자(관리자) 이메일. 마이그레이션 이전 공고는 null, 탈퇴로 회원 정보가 삭제된 경우 null")
    private final String writerEmail;
    @Schema(description = "등록일시")
    private final LocalDateTime createDate;
    @Schema(description = "만료 시각")
    private final LocalDateTime expireDate;
    @Schema(description = "적용 대상자")
    private final MemberType memberType;
    @Schema(description = "연결된 앱 버전 (앱의 최소 요구사항)")
    private final AppVersionResponse appVersion;

    private NoticeListDto(Notice notice) {
        this.id = notice.getId();
        this.type = notice.getType();
        this.title = notice.getTitle();
        this.writerId = notice.getWriter() != null ? notice.getWriter().getId() : null;
        this.writerEmail = MemberFallback.email(notice.getWriter());
        this.createDate = notice.getCreateDate();
        this.expireDate = notice.getExpireDate();
        this.memberType=notice.getMemberType();
        this.appVersion = AppVersionResponse.from(notice.getAppVersion());
    }

    public static NoticeListDto from(Notice notice) {
        return new NoticeListDto(notice);
    }
}
