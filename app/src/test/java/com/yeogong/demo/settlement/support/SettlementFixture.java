package com.yeogong.demo.settlement.support;

import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementMemo;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.mockito.Mockito.mock;

/** 지급요청 테스트용 정산 엔티티 — DB 없이 id만 채운 실제 엔티티를 만든다. */
public final class SettlementFixture {

    public static final Long CREATOR_ID = 7L;

    private SettlementFixture() {
    }

    public static Settlement settlement(Long id, long amount, LocalDate settlementDate) {
        Member creator = Member.builder()
                .email("creator@test.com")
                .nickName("창작자")
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(creator, "id", CREATOR_ID);

        Settlement settlement = new Settlement(mock(Performance.class), 1L, LocalDateTime.now(), creator,
                amount, settlementDate, new SettlementMemo(amount, 0L, new BigDecimal("6.5"), amount));
        ReflectionTestUtils.setField(settlement, "id", id);
        return settlement;
    }
}
