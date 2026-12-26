package com.yeogong.demo.mail.service;

import com.yeogong.demo.mail.domain.TicketMailData;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;

/**
 * 예매 성공·취소 메일 템플릿이 함께 쓰는 변수(예매 상세 표, 로고·앱 설치 QR 이미지)를 채운다.
 *
 * <p>로고·QR 이미지 주소는 {@code spring.cdnurl}(R2 CDN 호스트) + https 스킴 + 설정({@code mail.ticket.*-path})의
 * 경로를 조합해 만든다 — {@link com.yeogong.demo.s3file.service.S3Service#toCdnUrl}과 같은 조합 규칙이다.
 * cdnUrl·path 중 하나라도 비어 있으면 빈 문자열이 되고, 템플릿은 그 이미지 자리를 통째로 숨긴다.</p>
 */
@Component
public class TicketMailTemplateSupport {

    private static final String DEFAULT_DISCOUNT_LABEL = "일반";

    private final String logoUrl;
    private final String androidQrUrl;
    private final String iosQrUrl;

    public TicketMailTemplateSupport(@Value("${spring.cdnurl:}") String cdnUrl,
                                     @Value("${mail.ticket.logo-path:}") String logoPath,
                                     @Value("${mail.ticket.android-qr-path:}") String androidQrPath,
                                     @Value("${mail.ticket.ios-qr-path:}") String iosQrPath) {
        this.logoUrl = toCdnUrl(cdnUrl, logoPath);
        this.androidQrUrl = toCdnUrl(cdnUrl, androidQrPath);
        this.iosQrUrl = toCdnUrl(cdnUrl, iosQrPath);
    }

    private static String toCdnUrl(String cdnUrl, String path) {
        if (cdnUrl.isBlank() || path.isBlank()) {
            return "";
        }
        return "https://" + cdnUrl + "/" + path;
    }

    public Context baseContext(TicketMailData data) {
        Context context = new Context();
        context.setVariable("logoUrl", logoUrl);
        context.setVariable("androidQrUrl", androidQrUrl);
        context.setVariable("iosQrUrl", iosQrUrl);
        context.setVariable("buyerName", data.buyerName() != null ? data.buyerName() : data.nickName());
        context.setVariable("performanceTitle", data.performanceTitle());
        context.setVariable("reservationNumber", data.reservationNumber());
        context.setVariable("showDateTime", data.showDateTime());
        context.setVariable("venueName", data.venueName());
        context.setVariable("ticketCount", data.ticketCount());
        // 예매 1건에 할인유형 하나만 적용되는 동안은 적용 할인 이름(없으면 "일반") 하나로 채운다 — 양식 주석의 임시 사용 지침.
        context.setVariable("discountLabel",
                data.discountName() != null && !data.discountName().isBlank() ? data.discountName() : DEFAULT_DISCOUNT_LABEL);
        context.setVariable("occurredAt", data.occurredAt());
        return context;
    }

    public String subjectTitle(TicketMailData data) {
        return data.performanceTitle() != null ? data.performanceTitle() : "공연";
    }
}
