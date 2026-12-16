package com.yeogong.demo.payment.service;

import com.yeogong.demo.member.business.PartnerFieldRules;
import com.yeogong.demo.member.business.port.PlatformPartnerClient;
import com.yeogong.demo.member.business.repository.BusinessAuthRepository;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.payment.exception.IniAmlApiException;
import com.yeogong.demo.payment.service.IniAmlPartnerClient.IniAmlUpsertCommand;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * KG이니시스 AML "정보등록"(POST {@code /rest/api/openmall/upsert}) 기반 정산 파트너 등록/수정/보관.
 * (https://manual.inicis.com/iniweb/opmall_aml.html#popup_110 "정보등록" 탭)
 *
 * <p>원래 PortOne 플랫폼 파트너 API(POST/PATCH/GET {@code /platform/partners})로 구현돼 있었으나,
 * PortOne "정산자동화 서비스" 신청 자체가 막혀 있어({@code docs/SETTLEMENT_FLOW.md} 참고) 이니시스 AML
 * API로 교체했다. 실제 HTTP 호출·요청 인코딩(Base64)·해시(userHash) 생성은 {@link IniAmlPartnerClient}가
 * 맡고, 이 클래스는 우리 도메인(Member/BankCode)을 이니시스 필드로 매핑하는 역할만 한다. SDK 없이 순수
 * HTTP(RestTemplate)로 통신한다({@link com.yeogong.demo.config.payment.IniAmlConfig} 참고).</p>
 *
 * <p><b>PortOne 대비 달라진 점(의도적 결정):</b></p>
 * <ul>
 *   <li>계좌 실소유주 확인(구 PortOne {@code AccountClient})을 더 이상 거치지 않는다 — 이니시스
 *   "정보등록" API에는 대응하는 계좌 실명조회 API가 없고, 검증 없이 이관하기로 결정했다. 예금주명은
 *   여전히 본인인증에서 검증된 {@code Member.name}을 그대로 쓰지만({@code
 *   BusinessAuthService.requireVerifiedName}), 그 이름과 실제 계좌 명의가 일치하는지를 PG사 API로
 *   재확인하는 절차는 빠졌다 — 향후 이니시스 쪽에 별도 실명확인 API가 열리면 재검토가 필요하다.</li>
 *   <li>등록 여부 사전 조회(구 PortOne {@code GET /platform/partners/{id}})도 하지 않는다 — 이니시스
 *   "정보등록"에는 별도 조회 API가 없다. 신규/수정 여부는 이미 호출 측({@code BusinessAuthService})이
 *   로컬 DB({@code BusinessAuth} 존재 여부)로 판별해서 호출하므로 원격 조회가 필요 없다.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlatformPartnerClientService implements PlatformPartnerClient {

    // TODO: 판매자 유형(clId) — creator를 플랫폼 하위 판매자(서브몰, "2")로 등록한다고 가정했다.
    // 실제 계약/심사 조건에 따라 "1"(주몰)이 맞을 수도 있어 이니시스 기술지원 확인이 필요하다.
    private static final String CL_ID_SUB_MALL = "2";

    // TODO: 서비스타입(svcType) — 정산 지급 대상 계좌 등록이므로 "REQ"(지급)로 가정했다. 매뉴얼에는
    // "REQ"(지급)/"REF"(환불)만 정의돼 있을 뿐, 정보등록 시점에 이 값이 실제로 어떤 의미를 갖는지
    // 예시가 없어 확인이 필요하다.
    private static final String SVC_TYPE_PAYOUT = "REQ";

    /// 탈퇴한 회원의 파트너임을 이니시스 관리자 화면에서 알아볼 수 있도록 상호명 앞에 붙이는 표시.
    static final String WITHDRAWN_PARTNER_PREFIX = "[탈퇴회원] ";

    /// INS 거절 코드 중 "이미 등록된 상태"를 뜻할 수 있는 것.
    /// - EM04 "이미 사용중인 ID이므로 등록 불가능합니다" — 매뉴얼(opmall_aml.html "지급대행 AML 코드 상세") 기준, 실제 응답 코드.
    /// - 02·04 — 이니시스 담당자가 전달한 두 자리 결과코드 표(02 기등록 상태에서 등록 요청 포함, 04 등록 상태 관련). 실제
    ///   응답은 EM** 체계로 오고 있어 쓰이지 않을 가능성이 크지만 남겨 둔다. 다른 사유가 섞여 있어도 UPD까지 거절되면
    ///   원래 INS 에러를 그대로 던지므로 결과가 달라지지 않는다.
    private static final Set<String> MAYBE_ALREADY_REGISTERED_CODES = Set.of("EM04", "02", "04");

    /// UPD 거절 코드 중 "이니시스에 미등록인 판매자"를 뜻하는 것.
    /// - EM05 "수정 가능한 ID가 없습니다" — 매뉴얼 기준, 실제 응답 코드(미등록 idMall에 UPD).
    /// - 04 — 담당자 전달 표의 "미등록 상태에서 갱신요청". 위와 같은 이유로 남겨 둔다.
    private static final Set<String> NOT_REGISTERED_CODES = Set.of("EM05", "04");

    // BusinessAuthService.MAX_PARTNER_NAME_BYTES와 같은 값 — 등록 때와 같은 상호명 길이 한도를 지킨다.
    private static final int MAX_PARTNER_NAME_BYTES = 50;

    private final IniAmlPartnerClient iniAmlPartnerClient;
    private final BusinessAuthRepository businessAuthRepository;
    private final MemberAdvanceRepository memberAdvanceRepository;

    /// 신규 파트너 등록 — svcDmlCd="INS"에 대응.
    /// (호출 측 BusinessAuthService.submit()이 로컬 DB(BusinessAuth 존재 여부)로 신규/기존 여부를 판별해서
    /// 호출하므로 원격 존재 여부를 미리 확인하지 않고 INS로 등록을 시도한다.)
    ///
    /// 이니시스는 이미 등록된 idMall로 INS를 다시 보내면 에러를 돌려주고, 갱신은 UPD로만 된다(이니시스 확인).
    /// 그런데 "이니시스 등록은 됐는데 우리 DB 반영(markRegistrationSuccess)이 실패"하면 outbox 재시도·inbox 재실행이
    /// 같은 회원을 다시 INS로 보내 영영 실패한다. 그래서 INS가 "이미 등록됨"일 수 있는 코드로 거절되면 같은 값으로
    /// UPD를 한 번 더 시도한다 — 이미 등록된 파트너면 UPD가 성공해 등록 완료로 이어지고, 정말 미등록이었다면 UPD도
    /// "미등록 상태에서 갱신요청"으로 거절되므로 원래 INS 에러를 그대로 던진다.
    @Override
    public void registerPartnerIfAbsent(Member member, PartnerRequest request) {
        try {
            upsert(member, request, "INS");
        } catch (IniAmlApiException insFailure) {
            // 통신 실패면 resultCode가 null이다 — Set.of의 contains(null)은 NPE를 던지므로 먼저 거른다.
            String code = insFailure.resultCode();
            if (code == null || !MAYBE_ALREADY_REGISTERED_CODES.contains(code)) {
                throw insFailure;
            }
            log.warn("[PlatformPartnerClientService] 정보등록(INS) 거절 — 이미 등록된 파트너일 수 있어 UPD로 재시도. " +
                    "memberId={}, code={}", member.getId(), insFailure.resultCode());
            try {
                upsert(member, request, "UPD");
            } catch (IniAmlApiException updFailure) {
                insFailure.addSuppressed(updFailure);
                throw insFailure;
            }
            log.info("[PlatformPartnerClientService] 이미 등록된 파트너라 UPD로 갱신 — memberId={}", member.getId());
        }
    }

    /// 이미 등록된 파트너의 사업자·계좌 정보 수정 — svcDmlCd="UPD"에 대응.
    ///
    /// 로컬에는 BusinessAuth가 있지만 이니시스에는 등록된 적이 없는 경우(INS가 실패한 채 계좌를 수정했거나 연락처를
    /// 재동기화하는 경우)가 있다. 이니시스는 미등록 판매자의 UPD를 EM05("수정 가능한 ID가 없습니다")로 거절하므로,
    /// 그러면 같은 값으로 INS를 한 번 보내 등록해 정상 처리로 끝낸다. INS까지 거절되면 원래 UPD 에러를 그대로 던져
    /// MQ 재시도로 넘어간다.
    @Override
    public void updatePartner(Member member, PartnerRequest request) {
        try {
            upsert(member, request, "UPD");
        } catch (IniAmlApiException updFailure) {
            if (!isNotRegistered(updFailure)) {
                throw updFailure;
            }
            log.warn("[PlatformPartnerClientService] 정보수정(UPD) 거절 — 이니시스에 미등록인 파트너라 INS로 등록. memberId={}",
                    member.getId());
            try {
                upsert(member, request, "INS");
            } catch (IniAmlApiException insFailure) {
                updFailure.addSuppressed(insFailure);
                throw updFailure;
            }
            log.info("[PlatformPartnerClientService] 미등록 파트너를 INS로 등록 — memberId={}", member.getId());
        }
    }

    /// "이니시스에 미등록인 파트너"로 거절된 것인지 — 통신 실패(code 없음)면 false.
    private static boolean isNotRegistered(IniAmlApiException e) {
        return e.resultCode() != null && NOT_REGISTERED_CODES.contains(e.resultCode());
    }

    private void upsert(Member member, PartnerRequest request, String svcDmlCd) {
        String cdBank = request.getBankCode().toIniAmlBankCode();
        String phoneNumber = PartnerFieldRules.normalizePhoneNumber(member.getPhoneNumber());
        PartnerFieldRules.validate(request.getAccountHolderName(), request.getAccountNumber(), phoneNumber,
                member.getEmail(), request.getBirthDate());

        IniAmlUpsertCommand command = new IniAmlUpsertCommand(
                member.getId().toString(),      // idMall — PortOne 시절의 partnerId와 동일하게 회원 ID
                CL_ID_SUB_MALL,                  // clId
                null,                             // noComp — 사업자등록번호 검증은 하지 않는다(원천징수 비대상자)
                request.getPartnerName(),        // nmComp(상호명)
                request.getAccountHolderName(),  // nmBoss(대표자명) — 개인 창작자 본인이 곧 대표자
                request.getAccountHolderName(),  // nmRegist(예금주명)
                cdBank,
                request.getAccountNumber(),
                phoneNumber,                      // noTel — 숫자만(하이픈 제거)
                member.getEmail(),
                request.getBirthDate(),
                svcDmlCd,
                SVC_TYPE_PAYOUT
        );

        iniAmlPartnerClient.upsert(command);
    }

    /// 이니시스가 EM05(수정 가능한 ID가 없습니다)로 거절하면 표시할 파트너 자체가 없다는 뜻이라 정상 처리로 끝낸다 — 탈퇴
    /// 회원을 새로 등록할 이유는 없다.
    ///
    /// 회원 탈퇴에 따른 파트너 탈퇴 표시 — 파트너를 삭제(svcDmlCd="DEL")하지 않고, 같은 정보로 다시
    /// 등록(svcDmlCd="UPD")하면서 상호명(nmComp) 앞에 {@link #WITHDRAWN_PARTNER_PREFIX}를 붙인다.
    ///
    /// 파트너를 지우면 탈퇴 전에 생긴 정산을 지급요청할 수 없게 된다(지급요청은 회원 id(idMall)로 이 파트너를
    /// 찾는다). 그래서 파트너는 이니시스에 그대로 두고, 관리자가 이니시스 관리자 화면에서 상호명의 탈퇴 표시를
    /// 보고 남은 정산 지급이 끝난 뒤 직접 삭제한다.
    ///
    /// MQ 컨슈머(RabbitMqManager)에서 호출되므로 memberId만 받는다 — 대상 여부(계좌 인증을 등록했던
    /// 회원인지)는 발행 시점(MemberService.delete)에 판별되어 MemberMqEvent.markPartnerWithdrawn으로 온다.
    /// userHash 계산에 실제 계좌번호가 필요하므로(클래스 {@link IniAmlPartnerClient} javadoc의 "userHash 스펙")
    /// BusinessAuth와 Member를 다시 조회한다 — 둘 다 탈퇴 후처리 마지막(purgeMember)에 지워지므로 이 시점엔
    /// 아직 남아 있다. 재시도로 다시 불려도 같은 값으로 UPD를 한 번 더 보낼 뿐이라 안전하다.
    @Override
    public void markPartnerWithdrawn(Long memberId) {
        List<BusinessAuth> businessAuths = businessAuthRepository.findAllByMemberId(memberId);
        Member member = memberAdvanceRepository.findById(memberId).orElse(null);
        if (businessAuths.isEmpty() || member == null) {
            // 계좌 인증이나 회원 정보가 없으면 재등록에 필요한 값(계좌번호·예금주명)을 채울 수 없다 — 이미 후처리가
            // 끝나 지워진 경우라 이니시스 쪽 표시는 그때 이미 끝났다고 본다.
            log.warn("[PlatformPartnerClientService] 탈퇴 표시 대상 BusinessAuth/Member를 찾지 못해 건너뜀 — memberId={}",
                    memberId);
            return;
        }
        // 1:1 관계가 애플리케이션 레벨로 강제되므로(BusinessAuthService.submit) 정상적으로는 최대 1건이다.
        BusinessAuth businessAuth = businessAuths.get(businessAuths.size() - 1);
        String phoneNumber = PartnerFieldRules.normalizePhoneNumber(member.getPhoneNumber());
        String birthDate = formatBirthDate(member);
        PartnerFieldRules.validate(member.getName(), businessAuth.getAccountNumber(), phoneNumber,
                member.getEmail(), birthDate);

        IniAmlUpsertCommand command = new IniAmlUpsertCommand(
                memberId.toString(),                                    // idMall
                CL_ID_SUB_MALL,                                          // clId
                null,                                                    // noComp
                withdrawnPartnerName(businessAuth.getPartnerName()),     // nmComp — 탈퇴 표시를 붙인 상호명
                member.getName(),                                        // nmBoss — 개인 창작자 본인이 곧 대표자
                member.getName(),                                        // nmRegist(예금주명) — 등록/수정 때와 동일하게 본인인증 실명 사용
                businessAuth.getBankCode().toIniAmlBankCode(),           // cdBank
                businessAuth.getAccountNumber(),                         // noAcct(userHash 계산에 사용)
                phoneNumber,                                             // noTel — 숫자만(하이픈 제거)
                member.getEmail(),                                       // noEmail
                birthDate,                                               // bthDt
                "UPD",
                SVC_TYPE_PAYOUT
        );
        try {
            iniAmlPartnerClient.upsert(command);
        } catch (IniAmlApiException e) {
            if (!isNotRegistered(e)) {
                throw e;
            }
            log.info("[PlatformPartnerClientService] 탈퇴 표시 건너뜀 — 이니시스에 등록된 적 없는 파트너. memberId={}", memberId);
        }
    }

    /// 상호명 앞에 탈퇴 표시를 붙인다. 상호명은 등록 때 UTF-8 기준 {@link #MAX_PARTNER_NAME_BYTES}바이트로
    /// 제한돼 있으므로(BusinessAuthService.validatePartnerName) 표시를 붙여 넘치면 원래 상호명 뒤쪽을 글자 단위로
    /// 잘라 같은 한도 안에 맞춘다. 이미 표시가 붙어 있으면(재시도) 그대로 둔다.
    static String withdrawnPartnerName(String partnerName) {
        String name = partnerName == null ? "" : partnerName;
        if (name.startsWith(WITHDRAWN_PARTNER_PREFIX)) {
            return name;
        }
        String marked = WITHDRAWN_PARTNER_PREFIX + name;
        while (marked.getBytes(StandardCharsets.UTF_8).length > MAX_PARTNER_NAME_BYTES) {
            marked = marked.substring(0, marked.offsetByCodePoints(marked.length(), -1));
        }
        return marked;
    }

    /// BusinessAuthService.requireBirthDate와 동일한 포맷(yyyyMMdd)이지만, 여기서는 본인인증이 항상
    /// 끝나 있다고 전제할 수 없어(방어적으로) null-safe하게 만든다 — 하나라도 비어 있으면 null을 그대로
    /// 돌려주고, 이니시스 쪽 실패는 upsert() 호출부의 공통 에러 처리(IniAmlApiException)에 맡긴다.
    private static String formatBirthDate(Member member) {
        if (member == null || member.getYear() == null || member.getMonth() == null || member.getDay() == null) {
            return null;
        }
        return String.format("%04d%02d%02d", member.getYear(), member.getMonth(), member.getDay());
    }

}
