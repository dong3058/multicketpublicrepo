package com.yeogong.demo.report;

/** {@link com.yeogong.demo.inquiry.InquiryStatus}와 동일한 3단계 — 처리 대기(PENDING) / 승인(COMPLETED) / 반려(REJECTED). */
public enum ReportStatus {
    PENDING, COMPLETED, REJECTED;

    /** 메일 본문 등 사용자에게 보여줄 한글 표시 라벨. */
    public String label() {
        return switch (this) {
            case PENDING -> "처리 대기";
            case COMPLETED -> "조치 완료";
            case REJECTED -> "반려";
        };
    }
}
