package com.yeogong.demo.s3file.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Cloudflare R2 이벤트 알림을 중계하는 Worker가 보내는 웹훅 payload.
 * Worker가 R2 event notification(event_data)을 아래 형태로 평탄화하여 전송한다.
 * <pre>
 * {
 *   action: event_data.action,
 *   bucket: event_data.bucket,
 *   key: event_data.object.key,
 *   size: event_data.object.size,
 *   eTag: event_data.object.eTag,
 *   eventTime: event_data.eventTime,
 *   eventId: message.id,
 * }
 * </pre>
 */
@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class R2WebhookEventDto {

    private String action;
    private String bucket;
    private String key;
    private Long size;
    private String eTag;
    private String eventTime;
    private String eventId;
}
