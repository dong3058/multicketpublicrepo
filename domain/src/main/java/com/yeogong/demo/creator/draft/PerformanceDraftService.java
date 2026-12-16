package com.yeogong.demo.creator.draft;

import com.yeogong.demo.creator.draft.port.PerformanceDraftPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 공연 등록 임시저장(draft). 창작자 1명당 draft 1개(upsert)를 저장·조회·삭제한다.
 * content는 자유 형식 JSON을 {@link ObjectMapper}로 문자열 ↔ Map 변환해 저장한다
 * ({@link PerformanceDraft} 참고 — 등록 폼 스펙 변경에 스키마 마이그레이션이 엮이지 않도록).
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PerformanceDraftService {

    private final PerformanceDraftPort performanceDraftPort;
    private final MemberService memberService;
    private final ObjectMapper objectMapper;

    public PerformanceDraftResponse save(PerformanceDraftRequest request) {
        Member member = memberService.securityMemberRead();
        String content = serialize(request.content());

        PerformanceDraft draft = performanceDraftPort.findByMemberId(member.getId())
                .map(existing -> {
                    existing.updateContent(content);
                    return existing;
                })
                .orElseGet(() -> performanceDraftPort.save(
                        PerformanceDraft.builder()
                                .memberId(member.getId())
                                .content(content)
                                .build()));

        return toResponse(draft);
    }

    /** 저장된 draft가 없으면 {@code null}을 반환한다(미저장 상태를 오류로 취급하지 않음). */
    @Transactional(readOnly = true)
    public PerformanceDraftResponse get() {
        Member member = memberService.securityMemberRead();
        return performanceDraftPort.findByMemberId(member.getId())
                .map(this::toResponse)
                .orElse(null);
    }

    public void delete() {
        Member member = memberService.securityMemberRead();
        performanceDraftPort.deleteByMemberId(member.getId());
    }

    private PerformanceDraftResponse toResponse(PerformanceDraft draft) {
        return new PerformanceDraftResponse(draft.getId(), deserialize(draft.getContent()), draft.getUpdateDate());
    }

    private String serialize(Map<String, Object> content) {
        try {
            return objectMapper.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("임시저장 내용을 저장할 수 없습니다.", e);
        }
    }

    private Map<String, Object> deserialize(String content) {
        try {
            return objectMapper.readValue(content, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("임시저장 내용을 읽을 수 없습니다.", e);
        }
    }
}
