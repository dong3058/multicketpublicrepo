package com.yeogong.demo.fcm.service;

import com.google.firebase.messaging.*;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.redis.dto.SessionEntry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 알림 푸시(주문 알림, 공연 공지 알림)를 Firebase로 발송한다(RabbitMQ 컨슈머 전용).
 *
 * <p>호출 한 번이 수신자 한 명이다 — 여러 사람을 한 묶음으로 보내면 일부만 실패해도 묶음 전체를 다시 보내야 하기 때문이다.
 * 실패하면 예외를 던져 알림 inbox가 끝나지 않은 채 남고, 소비측이 다시 보낸다. 같은 알림이 여러 번 가도 기기가 알림 기록의
 * 읽음 여부를 확인해 한 번만 띄운다(푸시 data의 alarmId).</p>
 *
 * <p>무효 토큰(UNREGISTERED/INVALID_ARGUMENT)은 Redis에서 떼어낸다. 원래 {@code FcmService} 안에 있던 발송 로직을 외부
 * 연결(Firebase)만 따로 떼어 infra로 옮겼다 — 토큰 등록·유효성 확인은 domain의 {@code FcmService}에 남아 있다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FcmNotificationSender {

    private static final int FCM_BATCH_LIMIT = 500;

    private final MemberAuthStore redisUserInfoService;
    // FireBaseConfig의 @Configuration이 비활성화되어 있는 동안은 이 빈이 없다 — Optional로 받아서
    // 컨텍스트 기동 자체는 항상 되게 하고, 실제 전송 시점(sendAll)에서만 없으면 건너뛴다.
    private final Optional<FirebaseMessaging> firebaseMessaging;

    /**
     * 수신 회원의 살아 있는 세션 토큰 전부에 알림 하나를 보낸다. 알림 수신 동의는 outbox 적재 시점에 이미 걸렀다.
     *
     * @param alarmId 알림 기록 id — 기기가 읽음 여부를 물을 때 쓴다
     * @return 전송에 성공한 토큰 수
     */
    public int sendAlarm(AlarmNotificationEvent event, Long alarmId) {
        Long memberId = event.recipientMemberId();
        // 발송 대상은 DB가 아니라 회원의 Redis 세션 리스트에서 직접 읽는다 — 살아 있고 fcm 토큰이 등록된 세션만 온다.
        List<SessionEntry> sessions = redisUserInfoService.getFcmSendTargets(List.of(memberId))
                .getOrDefault(memberId, List.of());
        if (sessions.isEmpty()) {
            log.info("FCM 토큰 없음 - memberId: {}, alarmId: {}", memberId, alarmId);
            return 0;
        }
        Map<String, String> data = new HashMap<>();
        data.put("alarmId", String.valueOf(alarmId));
        data.put("sourceType", event.sourceType().name());
        data.put("sourceId", String.valueOf(event.sourceId()));

        int sent = sendAll(sessions, event.subject(), event.body(), data);
        log.info("알림 발송 - alarmId: {}, memberId: {}, 토큰 {}건 중 성공 {}건", alarmId, memberId, sessions.size(), sent);
        return sent;
    }

    // 500개씩 sendEach로 보낸다. 한 회원의 기기 중 하나라도 받았으면 성공으로 본다. 하나도 못 받았는데 일시 오류(무효 토큰이
    // 아닌 실패)가 있었거나 sendEach 호출 자체가 실패했으면 예외를 던져 다시 보내게 한다 — 이미 받은 기기는 읽음 여부 확인으로 거른다.
    private int sendAll(List<SessionEntry> sessions, String title, String body, Map<String, String> data) {
        if (firebaseMessaging.isEmpty()) {
            log.warn("FCM 비활성화 상태(FirebaseMessaging 빈 없음) — 전송 생략, {}건", sessions.size());
            return 0;
        }
        int sent = 0;
        int transientFailures = 0;
        RuntimeException callFailure = null;
        for (List<SessionEntry> batch : partition(sessions, FCM_BATCH_LIMIT)) {
            List<Message> messages = batch.stream().map(session -> buildMessage(session, title, body, data)).toList();
            try {
                List<SendResponse> responses = firebaseMessaging.get().sendEach(messages).getResponses();
                for (int i = 0; i < responses.size(); i++) {
                    SendResponse response = responses.get(i);
                    if (response.isSuccessful()) {
                        sent++;
                        continue;
                    }
                    MessagingErrorCode errorCode = response.getException() != null
                            ? response.getException().getMessagingErrorCode() : null;
                    if (errorCode == MessagingErrorCode.UNREGISTERED || errorCode == MessagingErrorCode.INVALID_ARGUMENT) {
                        detachQuietly(batch.get(i).fcmToken());
                    } else {
                        transientFailures++;
                        log.warn("FCM 전송 실패 - errorCode: {}", errorCode);
                    }
                }
            } catch (FirebaseMessagingException | RuntimeException e) {
                log.error("FCM sendEach 호출 실패 - {}건: {}", batch.size(), e.getMessage());
                if (callFailure == null) {
                    callFailure = new IllegalStateException("FCM sendEach 호출 실패 - " + e.getMessage(), e);
                }
            }
        }
        if (sent == 0 && callFailure != null) {
            throw callFailure;
        }
        if (sent == 0 && transientFailures > 0) {
            throw new IllegalStateException("FCM 전송 실패 - 받은 기기 없음, 일시 오류 " + transientFailures + "건");
        }
        return sent;
    }

    // 알림 표시 블록(notification) 없이 data만 보낸다 — notification이 있으면 앱이 백그라운드일 때 OS가 바로 띄워 버려, 기기가
    // 읽음 여부를 확인하고 이미 읽은 알림을 삼킬 기회가 없다. 제목·본문도 data에 실어 앱이 직접 띄운다.
    private Message buildMessage(SessionEntry session, String title, String body, Map<String, String> data) {
        Map<String, String> payload = new HashMap<>(data);
        payload.put("title", title);
        payload.put("body", body);
        Message.Builder builder = Message.builder()
                .setToken(session.fcmToken())
                .putAllData(payload);
        applyPlatformConfig(builder, session.platform(), payload);
        return builder.build();
    }

    // 무효 토큰을 Redis에서 떼어낸다(DB 장부 행은 지우지 않는다 — 순수 기록용). 실패해도 나머지 응답 처리를 막지 않게
    // 로그만 남긴다 — 남은 무효 토큰은 다음 발송 때 다시 정리된다.
    private void detachQuietly(String fcmToken) {
        try {
            redisUserInfoService.detachFcmToken(fcmToken);
        } catch (RuntimeException e) {
            log.warn("무효 FCM 토큰 정리 실패 - 다음 발송 때 다시 정리된다: {}", e.getMessage());
        }
    }

    private <T> List<List<T>> partition(List<T> list, int size) {
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            result.add(list.subList(i, Math.min(i + size, list.size())));
        }
        return result;
    }

    // 플랫폼별로 data 전용 메시지를 앱(워커)까지 깨워 전달하는 설정이 다르다 — Android는 높은 우선순위, iOS는 백그라운드
    // 푸시(content-available, apns-push-type=background — Apple 규칙상 우선순위 5), Web은 Web Push 프로토콜로 서비스 워커에 data를 넘긴다.
    // data는 Message 최상위에도 실려 있지만, Android/Web은 config에 data를 지정하면 최상위 data를 덮어써 버리기 때문에 동일하게 채운다.
    private void applyPlatformConfig(Message.Builder builder, FcmPlatform platform, Map<String, String> data) {
        switch (platform) {
            case ANDROID -> builder.setAndroidConfig(AndroidConfig.builder()
                    .setPriority(AndroidConfig.Priority.HIGH)
                    .putAllData(data)
                    .build());
            case IOS -> builder.setApnsConfig(ApnsConfig.builder()
                    .putHeader("apns-push-type", "background")
                    .putHeader("apns-priority", "5")
                    .putAllCustomData(new HashMap<String, Object>(data))
                    .setAps(Aps.builder().setContentAvailable(true).build())
                    .build());
            case WEB -> builder.setWebpushConfig(WebpushConfig.builder()
                    .putHeader("Urgency", "high")
                    .putAllData(data)
                    .build());
        }
    }
}
