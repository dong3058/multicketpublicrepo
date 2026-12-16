package com.yeogong.demo.inquiry.adapter;

import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import com.yeogong.demo.inquiry.port.InquiryPort;
import com.yeogong.demo.inquiry.repository.InquiryAdvanceRepository;
import com.yeogong.demo.inquiry.repository.InquiryRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link InquiryPort}의 JPA/QueryDSL 구현 — {@link InquiryRepository}, {@link InquiryAdvanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class InquiryPersistenceAdapter implements InquiryPort {

    private final InquiryRepository inquiryRepository;
    private final InquiryAdvanceRepository inquiryAdvanceRepository;

    @Override
    public int deleteAllByWriterId(Long memberId) {
        return inquiryRepository.deleteAllByWriterId(memberId);
    }

    @Override
    public Optional<Inquiry> findById(Long id) {
        return inquiryRepository.findById(id);
    }

    @Override
    public Inquiry save(Inquiry entity) {
        return inquiryRepository.save(entity);
    }

    @Override
    public InquiryListResponse getList(InquiryListRequest request) {
        return inquiryAdvanceRepository.getList(request);
    }

    @Override
    public InquiryListResponse getListByWriter(InquiryListRequest request, Long writerId) {
        return inquiryAdvanceRepository.getListByWriter(request, writerId);
    }
}
