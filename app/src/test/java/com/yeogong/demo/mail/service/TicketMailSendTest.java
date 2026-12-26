package com.yeogong.demo.mail.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.event.event.TicketMailEvent;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.domain.TicketMailData;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 예매 성공·취소 메일 — 제목(공연명 포함), 실제 템플릿(templates/mail/ticket-*.html) 렌더링 결과,
 * 공통 변수(TicketMailTemplateSupport), 옛 payload(새 필드 없음)의 "-" 대체 표시.
 *
 * <p>SMTP·Spring 컨텍스트 없이 실제 Thymeleaf 엔진으로 클래스패스의 템플릿을 그대로 렌더링한다.
 * {@code JavaMailSender}만 mock이며, 비동기 전송은 호출 스레드에서 바로 실행되는 executor로 바꾼다.</p>
 */
class TicketMailSendTest {

    private static final LocalDateTime SHOW_AT = LocalDateTime.of(2026, 12, 25, 19, 30);
    private static final LocalDateTime OCCURRED_AT = LocalDateTime.of(2026, 12, 2, 9, 15);

    private SpringTemplateEngine templateEngine;
    private JavaMailSender javaMailSender;
    private final TaskExecutor syncExecutor = Runnable::run;

    @BeforeEach
    void setUp() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        templateEngine = new SpringTemplateEngine();
        templateEngine.setTemplateResolver(resolver);

        javaMailSender = mock(JavaMailSender.class);
        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
    }

    private static final String CDN_URL = "cdn.test";

    /** 경로를 그대로 주면 CDN_URL과 조합해 "https://cdn.test/{path}"가 되고, 빈 경로면 결과도 빈 문자열이다. */
    private TicketMailTemplateSupport support(String logoPath, String androidQrPath, String iosQrPath) {
        return new TicketMailTemplateSupport(CDN_URL, logoPath, androidQrPath, iosQrPath);
    }

    private TicketPaymentSuccessMailSend successMailSend(TicketMailTemplateSupport support) {
        TicketPaymentSuccessMailSend mailSend =
                new TicketPaymentSuccessMailSend(javaMailSender, templateEngine, syncExecutor, support);
        ReflectionTestUtils.setField(mailSend, "sender", "noreply@test.com");
        return mailSend;
    }

    private TicketCancelMailSend cancelMailSend(TicketMailTemplateSupport support) {
        TicketCancelMailSend mailSend = new TicketCancelMailSend(javaMailSender, templateEngine, syncExecutor, support);
        ReflectionTestUtils.setField(mailSend, "sender", "noreply@test.com");
        return mailSend;
    }

    /** 새 필드를 모두 채운 메일 데이터. amount는 성공이면 결제액, 취소면 환불액. */
    private TicketMailData fullData(long amount) {
        return new TicketMailData("관객", "테스트 공연", SHOW_AT, amount, "payment-key-1", "예매자", "테스트 극장",
                3L, "조기예매", "카드", OCCURRED_AT, 12_000L, 1_500L, 10_500L);
    }

    @Nested
    @DisplayName("TicketMailTemplateSupport — 공통 템플릿 변수")
    class TemplateSupportTests {

        @Test
        @DisplayName("예매자명이 없으면(옛 payload) 닉네임으로, 할인 이름이 없거나 비어 있으면 '일반'으로 채운다")
        void fallsBackToNickNameAndDefaultDiscountLabel() {
            TicketMailTemplateSupport support = support("", "", "");
            TicketMailData noDiscount = new TicketMailData("관객", "테스트 공연", SHOW_AT, 10_000L,
                    null, null, null, null, null, null, null, null, null, null);
            TicketMailData blankDiscount = new TicketMailData("관객", "테스트 공연", SHOW_AT, 10_000L,
                    null, "예매자", null, null, "  ", null, null, null, null, null);

            Context legacy = support.baseContext(noDiscount);
            Context blank = support.baseContext(blankDiscount);

            assertThat(legacy.getVariable("buyerName")).isEqualTo("관객");
            assertThat(legacy.getVariable("discountLabel")).isEqualTo("일반");
            assertThat(blank.getVariable("buyerName")).isEqualTo("예매자");
            assertThat(blank.getVariable("discountLabel")).isEqualTo("일반");
        }

        @Test
        @DisplayName("할인 이름이 있으면 그대로, 설정의 로고·QR 주소도 그대로 컨텍스트에 넣는다")
        void putsDiscountNameAndImageUrls() {
            TicketMailTemplateSupport support = support("logo.png", "aos.png", "ios.png");

            Context context = support.baseContext(fullData(10_500L));

            assertThat(context.getVariable("discountLabel")).isEqualTo("조기예매");
            assertThat(context.getVariable("logoUrl")).isEqualTo("https://cdn.test/logo.png");
            assertThat(context.getVariable("androidQrUrl")).isEqualTo("https://cdn.test/aos.png");
            assertThat(context.getVariable("iosQrUrl")).isEqualTo("https://cdn.test/ios.png");
            assertThat(context.getVariable("reservationNumber")).isEqualTo("payment-key-1");
            assertThat(context.getVariable("ticketCount")).isEqualTo(3L);
            assertThat(context.getVariable("occurredAt")).isEqualTo(OCCURRED_AT);
        }

        @Test
        @DisplayName("제목용 공연명 — 없으면 '공연'으로 대신한다")
        void subjectTitle_fallsBackWhenTitleMissing() {
            TicketMailTemplateSupport support = support("", "", "");
            TicketMailData noTitle = new TicketMailData("관객", null, SHOW_AT, 0L,
                    null, null, null, null, null, null, null, null, null, null);

            assertThat(support.subjectTitle(fullData(0L))).isEqualTo("테스트 공연");
            assertThat(support.subjectTitle(noTitle)).isEqualTo("공연");
        }
    }

    @Nested
    @DisplayName("제목 — 공연명을 넣은 새 제목")
    class SubjectTests {

        @Test
        @DisplayName("성공 메일 제목은 '[멀티켓] {공연명} 예매가 확정되었습니다'")
        void successSubject() {
            assertThat(successMailSend(support("", "", "")).makeSubject((Object) fullData(10_500L)))
                    .isEqualTo("[멀티켓] 테스트 공연 예매가 확정되었습니다");
        }

        @Test
        @DisplayName("취소 메일 제목은 '[멀티켓] {공연명} 예매가 취소되었습니다'")
        void cancelSubject() {
            assertThat(cancelMailSend(support("", "", "")).makeSubject((Object) fullData(8_400L)))
                    .isEqualTo("[멀티켓] 테스트 공연 예매가 취소되었습니다");
        }

        @Test
        @DisplayName("sendMail은 데이터를 받는 makeSubject(Object)로 만든 제목을 실제 MimeMessage에 넣어 보낸다")
        void sendMail_usesDataAwareSubject() throws Exception {
            cancelMailSend(support("", "", "")).sendMail("buyer@test.com", fullData(8_400L));

            ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
            verify(javaMailSender).send(captor.capture());
            assertThat(captor.getValue().getSubject()).isEqualTo("[멀티켓] 테스트 공연 예매가 취소되었습니다");
        }
    }

    @Nested
    @DisplayName("성공 메일 본문(mail/ticket-payment-success)")
    class SuccessBodyTests {

        @Test
        @DisplayName("예매 상세(예매번호·예매자·관람일시·매수·할인·공연장)와 결제수단·결제 금액을 렌더링한다")
        void rendersDetailAndPayment() {
            String body = successMailSend(support("", "", "")).makeBody("buyer@test.com", fullData(10_500L));

            assertThat(body)
                    .contains("[멀티켓] 테스트 공연 예매가 확정되었습니다")
                    .contains("예매자님, 안녕하세요.")
                    .contains("2026.12.02에 예매가 정상적으로 완료되었습니다.")
                    .contains("payment-key-1")
                    .contains("2026.12.25 19:30")
                    .contains("3매 (조기예매)")
                    .contains("테스트 극장")
                    .contains("카드")
                    .contains("10,500원")
                    .doesNotContain("null");
        }

        @Test
        @DisplayName("로고·QR 주소가 비어 있으면 이미지 자리를 숨기고, 있으면 그 주소로 이미지를 넣는다")
        void imagesHiddenWhenUrlEmpty() {
            String hidden = successMailSend(support("", "", "")).makeBody("buyer@test.com", fullData(10_500L));
            String shown = successMailSend(support("logo.png", "aos.png", "ios.png"))
                    .makeBody("buyer@test.com", fullData(10_500L));

            assertThat(hidden).doesNotContain("alt=\"MulTicket\"")
                    .doesNotContain("Android 설치 QR코드")
                    .doesNotContain("iOS 설치 QR코드");
            assertThat(shown).contains("src=\"https://cdn.test/logo.png\"")
                    .contains("src=\"https://cdn.test/aos.png\"")
                    .contains("src=\"https://cdn.test/ios.png\"");
        }
    }

    @Nested
    @DisplayName("취소 메일 본문(mail/ticket-cancel)")
    class CancelBodyTests {

        @Test
        @DisplayName("환불 정보 — 상품 금액·할인 금액·결제 금액·취소수수료(결제액-환불액)·환불 금액을 렌더링한다")
        void rendersRefundBreakdown() {
            String body = cancelMailSend(support("", "", "")).makeBody("buyer@test.com", fullData(8_400L));

            assertThat(body)
                    .contains("[멀티켓] 테스트 공연 예매가 취소되었습니다")
                    .contains("2026.12.02 09:15에 요청하신 예매 취소가 정상적으로 처리되었습니다.")
                    .contains("payment-key-1")
                    .contains("3매 (조기예매)")
                    .contains("테스트 극장")
                    .contains("12,000원")   // 상품 금액
                    .contains("-1,500원")   // 할인 금액
                    .contains("10,500원")   // 결제 금액
                    .contains("-2,100원")   // 취소수수료 = 10,500 - 8,400
                    .contains("8,400원")    // 환불 금액
                    .doesNotContain("null");
        }

        @Test
        @DisplayName("환불액이 결제액보다 크면 취소수수료는 음수가 아니라 0으로 표시한다")
        void cancelFee_neverNegative() {
            TicketCancelMailSend mailSend = cancelMailSend(support("", "", ""));
            TicketMailData overRefund = new TicketMailData("관객", "테스트 공연", SHOW_AT, 11_000L, "payment-key-1",
                    "예매자", "테스트 극장", 3L, null, "카드", OCCURRED_AT, 12_000L, 1_500L, 10_500L);

            String body = mailSend.makeBody("buyer@test.com", overRefund);

            assertThat(body).contains("-0원").doesNotContain("--500원");
        }
    }

    @Nested
    @DisplayName("옛 payload — 메일 양식 변경 전에 적재돼 새 필드가 없는 TICKET_MAIL")
    class LegacyPayloadTests {

        private static final String LEGACY_PAYLOAD = "{\"mailType\":\"TICKET_CANCEL\",\"email\":\"buyer@test.com\","
                + "\"nickName\":\"관객\",\"performanceTitle\":\"테스트 공연\","
                + "\"showDateTime\":\"2026-12-25T19:30:00\",\"amount\":8000}";

        private TicketMailData toMailData(TicketMailEvent event) {
            // RabbitMqManager의 TICKET_MAIL 분기와 같은 매핑
            return new TicketMailData(event.nickName(), event.performanceTitle(), event.showDateTime(), event.amount(),
                    event.reservationNumber(), event.buyerName(), event.venueName(), event.ticketCount(),
                    event.discountName(), event.paymentMethod(), event.occurredAt(),
                    event.originalAmount(), event.discountAmount(), event.paidAmount());
        }

        @Test
        @DisplayName("역직렬화하면 새 필드(숫자 포함)는 예외 없이 null이 된다")
        void deserializesWithNullNewFields() throws Exception {
            ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

            TicketMailEvent event = objectMapper.readValue(LEGACY_PAYLOAD, TicketMailEvent.class);

            assertThat(event.mailType()).isEqualTo(EmailType.TICKET_CANCEL);
            assertThat(event.amount()).isEqualTo(8_000L);
            assertThat(event.reservationNumber()).isNull();
            assertThat(event.buyerName()).isNull();
            assertThat(event.ticketCount()).isNull();
            assertThat(event.occurredAt()).isNull();
            assertThat(event.originalAmount()).isNull();
            assertThat(event.discountAmount()).isNull();
            assertThat(event.paidAmount()).isNull();
        }

        @Test
        @DisplayName("새 필드가 null이어도 취소 메일이 렌더링되고, 빈 자리는 '-'·닉네임·'일반'으로 대신한다")
        void cancelBodyRendersWithDashes() throws Exception {
            TicketMailEvent event = new ObjectMapper().registerModule(new JavaTimeModule())
                    .readValue(LEGACY_PAYLOAD, TicketMailEvent.class);

            String body = cancelMailSend(support("", "", "")).makeBody("buyer@test.com", toMailData(event));

            assertThat(body)
                    .contains("관객님, 안녕하세요.")
                    .contains("-에 요청하신 예매 취소가 정상적으로 처리되었습니다.")
                    .contains("-매 (일반)")
                    .contains("8,000원")     // 환불 금액은 옛 payload에도 있다
                    .doesNotContain("null");
        }

        @Test
        @DisplayName("새 필드가 null이어도 성공 메일이 렌더링된다")
        void successBodyRendersWithDashes() {
            TicketMailData legacy = new TicketMailData("관객", "테스트 공연", SHOW_AT, 10_000L,
                    null, null, null, null, null, null, null, null, null, null);

            String body = successMailSend(support("", "", "")).makeBody("buyer@test.com", legacy);

            assertThat(body)
                    .contains("관객님, 안녕하세요.")
                    .contains("-에 예매가 정상적으로 완료되었습니다.")
                    .contains("-매 (일반)")
                    .contains("10,000원")
                    .doesNotContain("null");
        }
    }
}
