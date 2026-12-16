package com.yeogong.demo.payment.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * PortOne 웹훅 페이로드 DTO.
 *
 * <pre>
 * {
 *   "type"      : "Transaction.Cancelled",
 *   "timestamp" : "2024-04-25T10:00:00.000Z",
 *   "data"      : {
 *     "paymentId"      : "example-payment-id",
 *     "storeId"        : "store-ae356798-...",
 *     "transactionId"  : "55451513-...",
 *     "cancellationId" : "0cdd91e9-..."   // Cancelled / PartialCancelled 전용
 *   }
 * }
 * </pre>
 *
 * <p>처리 대상 타입: Transaction.Paid / Transaction.Failed /
 * Transaction.Cancelled / Transaction.PartialCancelled</p>
 */
@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class WebHookDto {

    /** 웹훅 이벤트 타입 (e.g. "Transaction.Paid") */
    private String type;

    /** 이벤트 발생 시각 (ISO-8601) */
    private String timestamp;

    /** 이벤트 상세 데이터 */
    private Data data;

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Data {

        /** 결제 ID (= PaymentIdGenerator가 발급해 Order.paymentKey에 저장해둔 값, 예: "order-3f2c1e8a-...") */
        private String paymentId;

        /** 상점 ID */
        private String storeId;

        /** 트랜잭션 ID */
        private String transactionId;

        /** 취소 ID — Transaction.Cancelled / Transaction.PartialCancelled 에서 포함 */
        @JsonProperty("cancellationId")
        private String cancellationId;
    }
}
