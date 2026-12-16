package com.yeogong.demo.slack;

import com.slack.api.Slack;
import com.slack.api.model.Attachment;
import com.slack.api.model.Field;
import com.slack.api.webhook.Payload;
import com.slack.api.webhook.WebhookResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@RequiredArgsConstructor
@Service
@Slf4j
public class SlackService {

    @Value("${slack.webHookUrl}")
    private String webHookUrl;
    private final Slack slack;

    public void createSlackMessage(SlackMsgDto slackMsgDto){
        try {
            Payload payload = Payload.builder()
                    .attachments(List.of(Attachment.builder()
                            .title(slackMsgDto.getSubject())
                            .text(slackMsgDto.getContent())
                            .fields(List.of(
                                    Field.builder()
                                            .title("시간")
                                            .value(slackMsgDto.getCreateAt().toString())
                                            .build()
                            ))
                            .build()))
                    .build();

            WebhookResponse webhookResponse=slack.send(webHookUrl, payload);
            if (webhookResponse.getCode() != 200) {
                log.error("Slack 전송 실패 - code: {}, message: {} subject:{} when:{}",
                        webhookResponse.getCode(),
                        webhookResponse.getMessage(),
                        slackMsgDto.getSubject(),
                        LocalDateTime.now()
                );
                throw new RuntimeException("Slack 알림 전송 실패");
            }
        }
        catch (Exception e){
            // Slack 알림은 부가 기능이므로 실패(webhook 오류로 위에서 던진 RuntimeException 포함)를
            // 여기서 삼켜 호출부의 본 로직에 영향을 주지 않는다.
            log.info("slack으로 메시지 전송중 에러발생:{}",e.getMessage());
        }
    }
}
