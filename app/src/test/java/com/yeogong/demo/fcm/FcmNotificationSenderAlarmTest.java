package com.yeogong.demo.fcm;

import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.SendResponse;
import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.fcm.service.FcmNotificationSender;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.redis.dto.SessionEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FcmNotificationSender#sendAlarm} — 한 기기라도 받으면 성공, 하나도 못 받았는데 일시 오류가 있었으면 예외로 다시 보내게
 * 한다. 메시지는 표시 블록 없이 data(알림 id·출처·제목·본문)만 싣는다. Firebase SDK는 외부 연결이라 mock으로 둔다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("FcmNotificationSender — 알림 한 건 발송")
class FcmNotificationSenderAlarmTest {

    private static final Long MEMBER_ID = 40L;
    private static final Long ALARM_ID = 120L;

    @Mock private MemberAuthStore memberAuthStore;
    @Mock private FirebaseMessaging firebaseMessaging;

    private FcmNotificationSender sender;
    private final AlarmNotificationEvent event = new AlarmNotificationEvent(
            MEMBER_ID, "위키드 구매 완료", "55,000원이 결제되었습니다", AlarmSourceType.ORDER, 345L);

    @BeforeEach
    void setUp() {
        sender = new FcmNotificationSender(memberAuthStore, Optional.of(firebaseMessaging));
    }

    private void sessions(SessionEntry... entries) {
        when(memberAuthStore.getFcmSendTargets(List.of(MEMBER_ID))).thenReturn(Map.of(MEMBER_ID, List.of(entries)));
    }

    private SessionEntry session(String token, FcmPlatform platform) {
        SessionEntry entry = mock(SessionEntry.class);
        when(entry.fcmToken()).thenReturn(token);
        when(entry.platform()).thenReturn(platform);
        return entry;
    }

    private SendResponse ok() {
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(true);
        return response;
    }

    private SendResponse fail(MessagingErrorCode code) {
        SendResponse response = mock(SendResponse.class);
        FirebaseMessagingException exception = mock(FirebaseMessagingException.class);
        when(exception.getMessagingErrorCode()).thenReturn(code);
        when(response.isSuccessful()).thenReturn(false);
        when(response.getException()).thenReturn(exception);
        return response;
    }

    private void responses(SendResponse... responses) throws FirebaseMessagingException {
        BatchResponse batch = mock(BatchResponse.class);
        when(batch.getResponses()).thenReturn(List.of(responses));
        when(firebaseMessaging.sendEach(anyList())).thenReturn(batch);
    }

    @Test
    @DisplayName("data에 알림 id·출처·제목·본문을 싣고, 표시 블록(notification)은 싣지 않는다")
    @SuppressWarnings("unchecked")
    void dataOnlyMessage() throws Exception {
        sessions(session("t1", FcmPlatform.ANDROID));
        responses(ok());

        assertThat(sender.sendAlarm(event, ALARM_ID)).isEqualTo(1);

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(firebaseMessaging).sendEach(captor.capture());
        Message message = captor.getValue().get(0);
        Map<String, String> data = (Map<String, String>) ReflectionTestUtils.getField(message, "data");
        assertThat(data).containsEntry("alarmId", "120")
                .containsEntry("sourceType", "ORDER")
                .containsEntry("sourceId", "345")
                .containsEntry("title", "위키드 구매 완료")
                .containsEntry("body", "55,000원이 결제되었습니다");
        assertThat(ReflectionTestUtils.getField(message, "notification")).isNull();
    }

    @Test
    @DisplayName("한 기기라도 받았으면 다른 기기의 일시 오류가 있어도 성공으로 끝낸다")
    void partialSuccess_noThrow() throws Exception {
        sessions(session("t1", FcmPlatform.ANDROID), session("t2", FcmPlatform.IOS));
        responses(ok(), fail(MessagingErrorCode.UNAVAILABLE));

        assertThat(sender.sendAlarm(event, ALARM_ID)).isEqualTo(1);
    }

    @Test
    @DisplayName("하나도 못 받았고 일시 오류가 있었으면 예외를 던져 다시 보내게 한다")
    void noneReceived_transient_throws() throws Exception {
        sessions(session("t1", FcmPlatform.WEB));
        responses(fail(MessagingErrorCode.UNAVAILABLE));

        assertThatThrownBy(() -> sender.sendAlarm(event, ALARM_ID)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("무효 토큰만 있어 못 받았으면 토큰을 떼어내고 예외 없이 0을 돌려준다(다시 보내도 받을 기기가 없다)")
    void onlyInvalidTokens_detachedNoThrow() throws Exception {
        sessions(session("dead", FcmPlatform.ANDROID));
        responses(fail(MessagingErrorCode.UNREGISTERED));

        assertThat(sender.sendAlarm(event, ALARM_ID)).isZero();
        verify(memberAuthStore).detachFcmToken("dead");
    }

    @Test
    @DisplayName("sendEach 호출 자체가 실패하면 예외를 던진다")
    void callFailure_throws() throws Exception {
        sessions(session("t1", FcmPlatform.ANDROID));
        when(firebaseMessaging.sendEach(anyList())).thenThrow(new RuntimeException("SDK 오류"));

        assertThatThrownBy(() -> sender.sendAlarm(event, ALARM_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SDK 오류");
    }
}
