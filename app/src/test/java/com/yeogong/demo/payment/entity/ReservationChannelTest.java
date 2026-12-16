package com.yeogong.demo.payment.entity;

import com.yeogong.demo.userlog.domain.DeviceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ReservationChannel.from — DeviceTypeResolver 결과를 예매 경로로 변환")
class ReservationChannelTest {

    @Test
    @DisplayName("IOS/ANDROID는 MOBILE, WEB은 WEB으로 변환된다")
    void from_mapsDeviceTypeToChannel() {
        assertThat(ReservationChannel.from(DeviceType.IOS)).isEqualTo(ReservationChannel.MOBILE);
        assertThat(ReservationChannel.from(DeviceType.ANDROID)).isEqualTo(ReservationChannel.MOBILE);
        assertThat(ReservationChannel.from(DeviceType.WEB)).isEqualTo(ReservationChannel.WEB);
    }
}
