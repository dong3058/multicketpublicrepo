package com.yeogong.demo.member.business;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * KG이니시스 AML "정보등록"(upsert) 요청 필드 규칙 — 매뉴얼(https://manual.inicis.com/iniweb/opmall_aml.html "정보등록")의
 * 길이·허용 문자 제한을 한 곳에 모은다. 계좌 인증 제출 시점({@code BusinessAuthService})에서 먼저 검사해 사용자에게 바로
 * 400을 돌려주고, 실제 호출 직전({@code PlatformPartnerClientService})에도 같은 규칙으로 다시 검사한다 — 회원 탈퇴 표시·
 * 연락처 재동기화처럼 제출 화면을 거치지 않는 경로도 있기 때문이다.
 *
 * <p>Base64 대상 필드(nmBoss/nmRegist/noAcct/noTel/noEmail)의 byte 제한은 <b>Base64로 인코딩한 뒤의 길이</b>로 검사한다
 * (이니시스 확인). 예를 들어 nmBoss 30byte는 인코딩 후 30자라, 평문으로는 UTF-8 22byte(한글 7자)까지다. 예외로
 * 생년월일(bthDt)은 매뉴얼상 8byte인데 8자리 숫자를 Base64로 바꾸면 12자가 되어 인코딩 기준으로는 맞출 수 없으므로,
 * 평문 {@code yyyyMMdd} 8자리로 검사한다.</p>
 */
public final class PartnerFieldRules {

    /** nmBoss(대표자명) — Base64 인코딩 후 30byte. */
    public static final int MAX_REPRESENTATIVE_NAME_BYTES = 30;
    /** nmRegist(예금주명) — Base64 인코딩 후 50byte. */
    public static final int MAX_ACCOUNT_HOLDER_NAME_BYTES = 50;
    /** noAcct(계좌번호) — Base64 인코딩 후 20byte. */
    public static final int MAX_ACCOUNT_NUMBER_BYTES = 20;
    /** noTel(휴대전화번호) — Base64 인코딩 후 20byte. 숫자만 보내므로 11자리 휴대폰 번호는 16byte가 된다. */
    public static final int MAX_PHONE_NUMBER_BYTES = 20;
    /** noEmail(이메일) — Base64 인코딩 후 60byte. */
    public static final int MAX_EMAIL_BYTES = 60;

    /** nmRegist(예금주명) 허용 문자 — 한글, 영문, 숫자, 공백, ( ) & / - ' , . · (매뉴얼 명시). */
    private static final Pattern ACCOUNT_HOLDER_NAME_ALLOWED = Pattern.compile("^[가-힣a-zA-Z0-9 ()&/\\-',.·]+$");
    private static final Pattern DIGITS = Pattern.compile("^[0-9]+$");
    private static final Pattern BIRTH_DATE = Pattern.compile("^[0-9]{8}$");

    private PartnerFieldRules() {
    }

    /**
     * 정보등록에 보낼 값을 검사한다. 하나라도 어기면 {@link IllegalArgumentException}(400)을 던진다.
     *
     * @param accountHolderName 예금주명이자 대표자명(개인 창작자 본인 실명) — nmBoss·nmRegist 둘 다에 쓰인다
     * @param phoneNumber       {@link #normalizePhoneNumber}로 숫자만 남긴 휴대전화번호
     * @param birthDate         {@code yyyyMMdd}
     */
    public static void validate(String accountHolderName, String accountNumber, String phoneNumber,
                                String email, String birthDate) {
        requireText(accountHolderName, "예금주명(본인인증 실명)");
        if (!ACCOUNT_HOLDER_NAME_ALLOWED.matcher(accountHolderName).matches()) {
            throw new IllegalArgumentException(
                    "예금주명에는 한글, 영문, 숫자, 공백과 ( ) & / - ' , . · 만 쓸 수 있습니다: " + accountHolderName);
        }
        requireEncodedLength(accountHolderName, MAX_REPRESENTATIVE_NAME_BYTES, "대표자명(본인인증 실명)");
        requireEncodedLength(accountHolderName, MAX_ACCOUNT_HOLDER_NAME_BYTES, "예금주명(본인인증 실명)");

        requireText(accountNumber, "정산 계좌번호");
        if (!DIGITS.matcher(accountNumber).matches()) {
            throw new IllegalArgumentException("정산 계좌번호는 숫자만 입력해야 합니다.");
        }
        requireEncodedLength(accountNumber, MAX_ACCOUNT_NUMBER_BYTES, "정산 계좌번호");

        requireText(phoneNumber, "휴대전화번호");
        if (!DIGITS.matcher(phoneNumber).matches()) {
            throw new IllegalArgumentException("휴대전화번호는 숫자만 보낼 수 있습니다.");
        }
        requireEncodedLength(phoneNumber, MAX_PHONE_NUMBER_BYTES, "휴대전화번호");

        requireText(email, "이메일");
        requireEncodedLength(email, MAX_EMAIL_BYTES, "이메일");

        if (birthDate == null || !BIRTH_DATE.matcher(birthDate).matches()) {
            throw new IllegalArgumentException("생년월일은 yyyyMMdd 8자리여야 합니다.");
        }
    }

    /** 휴대전화번호에서 숫자만 남긴다(하이픈·공백 제거). null이면 null. */
    public static String normalizePhoneNumber(String phoneNumber) {
        return phoneNumber == null ? null : phoneNumber.replaceAll("[^0-9]", "");
    }

    /** Base64 인코딩 후 길이(byte) — Base64 결과는 ASCII라 문자 수가 곧 byte 수다. */
    static int encodedLength(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)).length();
    }

    private static void requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " 값이 없어 정산 파트너로 등록할 수 없습니다.");
        }
    }

    private static void requireEncodedLength(String value, int maxBytes, String label) {
        int length = encodedLength(value);
        if (length > maxBytes) {
            throw new IllegalArgumentException(label + "이(가) 너무 깁니다 — KG이니시스 제한은 Base64 인코딩 후 "
                    + maxBytes + "byte인데 " + length + "byte입니다.");
        }
    }
}
