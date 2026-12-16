package com.yeogong.demo.member.service;

import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.exception.WithdrawalNotAllowedException;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.WithdrawalBlockReason;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.WithdrawalEligibilityResponse;
import com.yeogong.demo.member.dto.WithdrawalEligibilityResponse.BlockReason;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 회원 탈퇴 제한 규칙.
 * <ul>
 *   <li>관객/창작자 공통 — 본인이 산 정상 예매(SUCCESS) 중 관람일이 지나지 않은(당일 포함) 티켓이 있으면 불가.</li>
 *   <li>창작자 — 본인이 등록한 공연에 예매 가능한 회차가 열려 있으면 불가.</li>
 *   <li>창작자 — 본인이 등록한 공연에 관객이 산 정상 예매 중 관람일이 지나지 않은 건이 있으면 불가.</li>
 * </ul>
 * 탈퇴 버튼은 앱 정책상 항상 노출하므로, 막을 때는 사유와 탈퇴 가능일(마지막 관람일 다음 날)을 함께 돌려준다.
 * 결제대기(PENDING)/환불 진행중 건은 체크 대상이 아니다 — 탈퇴 후 뒤늦게 확정되는 결제는 결제 확정 단계에서
 * 따로 막는다(OrderRepository.existsByOrderIdAndMemberWithdrawn).
 */
@Service
@RequiredArgsConstructor
public class MemberWithdrawalEligibilityService {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy년 M월 d일");

    private final OrderPort orderPort;
    private final TicketDatePort ticketDatePort;

    WithdrawalEligibilityResponse check(Member member) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime todayStart = now.toLocalDate().atStartOfDay();
        List<BlockReason> reasons = new ArrayList<>();

        orderPort.findLastEnableDateByMemberId(member.getId(), TicketOrderStatus.SUCCESS, todayStart)
                .ifPresent(last -> reasons.add(datedReason(WithdrawalBlockReason.UPCOMING_TICKET,
                        "관람 예정인 티켓이 있어 탈퇴할 수 없습니다.", last)));

        if (member.getMemberType() == MemberType.CREATOR) {
            // 오픈런도 시즌마다 회차를 명시적으로 등록하므로 마지막 회차 날짜가 곧 탈퇴 가능일 기준이다.
            ticketDatePort.findLastBookableEnableDateByCreatorId(member.getId(), now)
                    .ifPresent(last -> reasons.add(datedReason(WithdrawalBlockReason.ON_SALE_PERFORMANCE,
                            "판매 중인 공연이 있어 탈퇴할 수 없습니다.", last)));

            orderPort.findLastEnableDateByCreatorId(member.getId(), TicketOrderStatus.SUCCESS, todayStart)
                    .ifPresent(last -> reasons.add(datedReason(WithdrawalBlockReason.UPCOMING_AUDIENCE_RESERVATION,
                            "관람일이 남은 관객 예매가 있어 탈퇴할 수 없습니다.", last)));
        }

        return WithdrawalEligibilityResponse.of(reasons);
    }

    /** 탈퇴 요청 직전 가드 — 막힌 사유가 있으면 사유와 탈퇴 가능일을 실은 예외를 던진다. */
    public void assertWithdrawable(Member member) {
        WithdrawalEligibilityResponse eligibility = check(member);
        if (!eligibility.withdrawable()) {
            String message = eligibility.reasons().stream()
                    .map(BlockReason::message)
                    .collect(Collectors.joining("\n"));
            throw new WithdrawalNotAllowedException(message, eligibility);
        }
    }

    // 관람 당일까지는 막고 다음 날부터 탈퇴할 수 있다.
    private BlockReason datedReason(WithdrawalBlockReason code, String prefix, LocalDateTime lastEnableDate) {
        LocalDate availableFrom = lastEnableDate.toLocalDate().plusDays(1);
        return new BlockReason(code, prefix + " " + availableFrom.format(DATE_FORMAT) + "부터 탈퇴할 수 있습니다.",
                availableFrom);
    }
}
