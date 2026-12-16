package com.yeogong.demo.creator;

import com.yeogong.demo.creator.dto.CreatorReservationHistoryRowDto;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.TicketType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CreatorReservationHistoryRowDto} — daysUntilPerformance 계산과 연락처 마스킹은 생성자가
 * 직접 계산하고(나머지 생성자 인자는 QueryDSL 프로젝션 값을 그대로 담음), genres는 생성자 밖에서
 * {@code assignGenres()}로 나중에 채워지는 필드다(리포지토리의 2차 배치 조회 결과를 담는 자리).
 */
class CreatorReservationHistoryRowDtoTest {

    @Test
    @DisplayName("관람일이 미래면 daysUntilPerformance는 양수다")
    void futureEnableDate_positiveDaysUntilPerformance() {
        LocalDateTime enableDate = LocalDateTime.now().plusDays(5).withHour(19);

        CreatorReservationHistoryRowDto dto = buildDto(enableDate);

        assertThat(dto.getDaysUntilPerformance()).isEqualTo(5L);
    }

    @Test
    @DisplayName("관람일이 오늘이면 daysUntilPerformance는 0이다")
    void todayEnableDate_zeroDaysUntilPerformance() {
        LocalDateTime enableDate = LocalDateTime.now();

        CreatorReservationHistoryRowDto dto = buildDto(enableDate);

        assertThat(dto.getDaysUntilPerformance()).isZero();
    }

    @Test
    @DisplayName("관람일이 이미 지났으면 daysUntilPerformance는 음수다")
    void pastEnableDate_negativeDaysUntilPerformance() {
        LocalDateTime enableDate = LocalDateTime.now().minusDays(3);

        CreatorReservationHistoryRowDto dto = buildDto(enableDate);

        assertThat(dto.getDaysUntilPerformance()).isEqualTo(-3L);
    }

    @Test
    @DisplayName("enableDate가 null이면 daysUntilPerformance도 null이다")
    void nullEnableDate_nullDaysUntilPerformance() {
        CreatorReservationHistoryRowDto dto = buildDto(null);

        assertThat(dto.getDaysUntilPerformance()).isNull();
    }

    @Test
    @DisplayName("전화번호는 뒤 4자리만 남기고 마스킹된다")
    void reserverPhone_masked() {
        CreatorReservationHistoryRowDto dto = new CreatorReservationHistoryRowDto(
                1L, 10L, "레미제라블", "poster.jpg", "블루스퀘어", LocalDateTime.now(), TicketOrderStatus.SUCCESS,
                "홍길동", 2L, "01012345678", "카드");

        assertThat(dto.getReserverPhone()).isEqualTo("***-****-5678");
        assertThat(dto.getSeatType()).isEqualTo(TicketType.NORMAL);
        assertThat(dto.getPaymentMethod()).isEqualTo("카드");
        assertThat(dto.getPosterUrl()).isEqualTo("poster.jpg");
    }

    @Test
    @DisplayName("genres는 기본값이 빈 리스트이고, assignGenres로 채운 뒤에는 그 값을 그대로 반환한다")
    void genres_defaultEmpty_thenAssignable() {
        CreatorReservationHistoryRowDto dto = buildDto(LocalDateTime.now());
        assertThat(dto.getGenres()).isEmpty();

        dto.assignGenres(List.of(GenreType.MUSICAL, GenreType.PLAY));

        assertThat(dto.getGenres()).containsExactly(GenreType.MUSICAL, GenreType.PLAY);
    }

    @Test
    @DisplayName("assignGenres(null)을 넘기면 빈 리스트로 채워진다")
    void assignGenres_null_fallsBackToEmptyList() {
        CreatorReservationHistoryRowDto dto = buildDto(LocalDateTime.now());

        dto.assignGenres(null);

        assertThat(dto.getGenres()).isEmpty();
    }

    private CreatorReservationHistoryRowDto buildDto(LocalDateTime enableDate) {
        return new CreatorReservationHistoryRowDto(
                1L, 10L, "레미제라블", "poster.jpg", "블루스퀘어", enableDate, TicketOrderStatus.SUCCESS,
                "홍길동", 2L, "01012345678", "카드");
    }
}
