package com.yeogong.demo.userlog.metaData;

import com.yeogong.demo.userlog.MetaData;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.userlog.domain.RefType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class UserLogEntityTest {

    @Test
    @DisplayName("빌더로 UserLog를 생성하면 모든 필드가 정상 매핑된다")
    void builder_mapsAllFields() {
        LocalDateTime now = LocalDateTime.now();

        UserLog userLog = UserLog.builder()
                .actionType(ActionType.SEARCH)
                .refType(RefType.PERFORMANCE)
                .refId(10L)
                .actAt(now)
                .build();

        assertThat(userLog.getActionType()).isEqualTo(ActionType.SEARCH);
        assertThat(userLog.getRefType()).isEqualTo(RefType.PERFORMANCE);
        assertThat(userLog.getRefId()).isEqualTo(10L);
        assertThat(userLog.getActAt()).isEqualTo(now);
        assertThat(userLog.getGender()).isNull();
        assertThat(userLog.getAge()).isNull();
    }

    @Test
    @DisplayName("updateDeviceType 호출 시 deviceType이 변경된다")
    void updateDeviceType_changesField() {
        UserLog userLog = UserLog.builder()
                .actionType(ActionType.TAG_CLICK)
                .actAt(LocalDateTime.now())
                .build();

        userLog.updateDeviceType(DeviceType.IOS);

        assertThat(userLog.getDeviceType()).isEqualTo(DeviceType.IOS);
    }

    @Test
    @DisplayName("updateDeviceType을 두 번 호출하면 마지막 값으로 덮어쓴다")
    void updateDeviceType_overwritesPreviousValue() {
        UserLog userLog = UserLog.builder()
                .actionType(ActionType.SEARCH)
                .actAt(LocalDateTime.now())
                .build();

        userLog.updateDeviceType(DeviceType.WEB);
        userLog.updateDeviceType(DeviceType.ANDROID);

        assertThat(userLog.getDeviceType()).isEqualTo(DeviceType.ANDROID);
    }

    @Test
    @DisplayName("ActionType.SEARCH_RESULT_CLICK과 RefType.COMMENT 조합도 정상 생성된다")
    void builder_withCommentRefType() {
        UserLog userLog = UserLog.builder()
                .actionType(ActionType.SEARCH_RESULT_CLICK)
                .refType(RefType.COMMENT)
                .refId(99L)
                .actAt(LocalDateTime.now())
                .build();

        assertThat(userLog.getActionType()).isEqualTo(ActionType.SEARCH_RESULT_CLICK);
        assertThat(userLog.getRefType()).isEqualTo(RefType.COMMENT);
        assertThat(userLog.getRefId()).isEqualTo(99L);
    }

    @Test
    @DisplayName("updateMetaData에 MetaData 구현체를 전달하면 저장된다")
    void updateMetaData_storesMetaData() {
        UserLog userLog = UserLog.builder()
                .actionType(ActionType.PERFORMANCE_VIEW)
                .actAt(LocalDateTime.now())
                .build();

        MetaData metaData = mock(MetaData.class);
        userLog.updateMetaData(metaData);

        assertThat(userLog.getMetaData()).isSameAs(metaData);
    }
}
