package com.yeogong.demo.report;

/**
 * 공연 신고 사유. task.md 요구사항에 따라 자유 텍스트가 아니라 정해진 값 중에서만 고르도록
 * 제한한다 — 신고 사유가 자유 텍스트였을 때는 관리자가 유형별로 집계·필터링하기 어렵고, 욕설·
 * 무의미한 문자열 같은 오남용도 막을 방법이 없었다. {@link ReportStatus}와 동일하게 관리자
 * 화면·메일 등에 노출할 한글 표시 라벨은 {@link #label()}로 제공한다.
 */
public enum ReportReason {
    /** 창작자가 아닌 제3자가 만든 콘텐츠(포스터, 소개글 등)를 무단으로 사용한 경우 */
    COPYRIGHT_INFRINGEMENT,
    /** 실제로 열리지 않거나 사실과 다른 정보로 관객을 속이는 경우 */
    FRAUD_OR_FALSE_INFORMATION,
    /** 욕설·혐오·선정성 등 부적절한 콘텐츠가 포함된 경우 */
    INAPPROPRIATE_CONTENT,
    /** 공연과 무관한 광고·도배성 게시 */
    SPAM,
    /** 위 항목에 해당하지 않는 그 외 사유 */
    ETC;

    /** 관리자 화면·안내 메일 등 사용자에게 보여줄 한글 표시 라벨. */
    public String label() {
        return switch (this) {
            case COPYRIGHT_INFRINGEMENT -> "저작권 침해";
            case FRAUD_OR_FALSE_INFORMATION -> "사기/허위 정보";
            case INAPPROPRIATE_CONTENT -> "부적절한 콘텐츠";
            case SPAM -> "스팸/도배성 게시";
            case ETC -> "기타";
        };
    }
}
