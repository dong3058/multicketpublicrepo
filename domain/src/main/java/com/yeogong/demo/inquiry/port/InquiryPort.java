package com.yeogong.demo.inquiry.port;

import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import java.util.Optional;

/** inquiry 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.inquiry.adapter.InquiryPersistenceAdapter}가 맡는다. */
public interface InquiryPort {

    int deleteAllByWriterId(Long memberId);

    Optional<Inquiry> findById(Long id);

    Inquiry save(Inquiry entity);

    InquiryListResponse getList(InquiryListRequest request);

    InquiryListResponse getListByWriter(InquiryListRequest request, Long writerId);
}
