package com.yeogong.demo.slack;

import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
public class SlackMsgDto {

    private String subject;
    private String content;
    private LocalDateTime createAt;

    @Builder
    public SlackMsgDto(String subject, String content, LocalDateTime createAt) {
        this.subject = subject;
        this.content = content;
        this.createAt = createAt;
    }
}
