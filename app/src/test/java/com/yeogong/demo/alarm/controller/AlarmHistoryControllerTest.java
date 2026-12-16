package com.yeogong.demo.alarm.controller;

import com.yeogong.demo.alarm.dto.AlarmReadStatusResponse;
import com.yeogong.demo.alarm.service.AlarmHistoryService;
import com.yeogong.demo.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AlarmHistoryController}의 읽음 여부 조회·읽음 처리 — 경로의 알림 id를 그대로 서비스에 넘기고 결과를 200으로 돌려준다.
 * 본인 알림 판정·404는 서비스 테스트({@code AlarmHistoryReadStatusServiceTest})가 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AlarmHistoryController — 읽음 여부 조회·읽음 처리")
class AlarmHistoryControllerTest {

    @Mock private AlarmHistoryService alarmHistoryService;

    @InjectMocks private AlarmHistoryController controller;

    @Test
    @DisplayName("GET /{alarmId}/read — 알림 id를 서비스에 넘기고 읽음 여부를 200으로 돌려준다")
    void getReadStatus_delegates() {
        AlarmReadStatusResponse status = new AlarmReadStatusResponse(120L, false);
        when(alarmHistoryService.getReadStatus(120L)).thenReturn(status);

        ResponseEntity<AlarmReadStatusResponse> result = controller.getReadStatus(120L);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(status);
        verify(alarmHistoryService).getReadStatus(120L);
    }

    @Test
    @DisplayName("PATCH /{alarmId}/read — 알림 id를 서비스에 넘기고 read=true를 200으로 돌려준다")
    void markRead_delegates() {
        AlarmReadStatusResponse status = new AlarmReadStatusResponse(120L, true);
        when(alarmHistoryService.markRead(120L)).thenReturn(status);

        ResponseEntity<AlarmReadStatusResponse> result = controller.markRead(120L);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(status);
        verify(alarmHistoryService).markRead(120L);
    }

    @Test
    @DisplayName("서비스가 404(없거나 남의 알림)를 던지면 그대로 전파한다")
    void markRead_notFound_propagates() {
        when(alarmHistoryService.markRead(120L)).thenThrow(new ResourceNotFoundException("없는 알림입니다"));

        assertThatThrownBy(() -> controller.markRead(120L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
