package com.yeogong.demo.settlement.service;

import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.dto.SettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementTransferResultUpdateRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 관리자용 정산 조회/조작 — 커서 목록·상세 조회와, 정산 상세 화면에서 관리자가 버튼으로 직접 트리거하는 지급요청·재시도·
 * 결과 정정 API를 담당한다. 상태 전이와 이니시스 호출은 {@link SettlementTransferService}가 한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettlementAdminService {

    private final SettlementPort settlementPort;
    private final SettlementTransferService settlementTransferService;
    private final PlatformTransactionManager transactionManager;

    @Transactional(readOnly = true)
    public SettlementListResponse getList(SettlementListRequest request) {
        return settlementPort.getList(request);
    }

    @Transactional(readOnly = true)
    public SettlementDetailResponse getDetail(Long id) {
        return SettlementDetailResponse.from(findById(id));
    }

    /**
     * 정산 상세 화면의 "PG사로 정산요청 보내기" 버튼 — 정산을 PROCESSING으로 바꾸고 지급요청 outbox 메시지를
     * 적재한 뒤 상세를 돌려준다. 실제 이니시스 지급요청은 메시지 소비 쪽에서 비동기로 나간다. PENDING이 아닌 건은
     * {@code Settlement.assertTransferRequestable}이 400으로 거절한다.
     */
    // 메서드 전체에는 트랜잭션을 걸지 않는다 — 상태 전이와 outbox 적재의 트랜잭션은 SettlementTransferService가 열고,
    // 그 커밋이 끝난 뒤 상세를 읽는다. 상세는 별도 읽기 전용 트랜잭션에서 만든다: 같은 클래스의 getDetail()을 직접
    // 부르면 프록시를 거치지 않아 @Transactional이 적용되지 않고(open-in-view도 꺼져 있다), 공연·회원 지연 로딩이
    // LazyInitializationException으로 실패해 지급요청은 접수됐는데 500이 나간다.
    public SettlementDetailResponse requestPgTransfer(Long id) {
        log.info("[SettlementAdmin] PG사 정산요청 API 호출됨(관리자 수동 트리거). settlementId={}", id);
        settlementTransferService.requestTransfer(id);
        return readDetail(id);
    }

    /**
     * 정산 상세 화면의 "재시도" 버튼 — FAILED 정산을 새 X-Request-ID로 PROCESSING으로 되돌리고 지급요청 outbox를 적재한 뒤
     * 상세를 돌려준다. 이번 시도도 한 번만 하고, 실패하면 다시 FAILED가 된다.
     */
    // requestPgTransfer와 같은 이유로 메서드에는 트랜잭션을 걸지 않는다.
    public SettlementDetailResponse retryPgTransfer(Long id) {
        log.info("[SettlementAdmin] 지급요청 재시도 API 호출됨(관리자 수동 트리거). settlementId={}", id);
        settlementTransferService.retryTransfer(id);
        return readDetail(id);
    }

    /**
     * 지급요청 결과 정정 — 이니시스 송금결과와 대조해 어긋난 정산을 REQUESTED/FAILED로 바꾸고 같은 시도의 inbox도 맞춘다.
     */
    // requestPgTransfer와 같은 이유로 메서드에는 트랜잭션을 걸지 않는다.
    public SettlementDetailResponse overrideTransferResult(Long id, SettlementTransferResultUpdateRequest request) {
        log.info("[SettlementAdmin] 지급요청 결과 정정 API 호출됨. settlementId={}, status={}", id, request.status());
        settlementTransferService.overrideTransferResult(id, request.status(), request.reason());
        return readDetail(id);
    }

    private SettlementDetailResponse readDetail(Long id) {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        return readOnly.execute(status -> SettlementDetailResponse.from(findById(id)));
    }

    private Settlement findById(Long id) {
        return settlementPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 정산입니다. id=" + id));
    }
}
