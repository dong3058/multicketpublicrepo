package com.yeogong.demo.notice.adapter;

import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.port.NoticePort;
import com.yeogong.demo.notice.repository.NoticeAdvanceRepository;
import com.yeogong.demo.notice.repository.NoticeRepository;
import com.yeogong.demo.userlog.domain.DeviceType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link NoticePort}의 JPA/QueryDSL 구현 — {@link NoticeRepository}, {@link NoticeAdvanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class NoticePersistenceAdapter implements NoticePort {

    private final NoticeRepository noticeRepository;
    private final NoticeAdvanceRepository noticeAdvanceRepository;

    @Override
    public void delete(Notice entity) {
        noticeRepository.delete(entity);
    }

    @Override
    public Optional<Notice> findById(Long id) {
        return noticeRepository.findById(id);
    }

    @Override
    public List<Notice> findByTypeInAndExpireDateAfterOrderByCreateDateDesc(Collection<NoticeType> types, LocalDateTime now) {
        return noticeRepository.findByTypeInAndExpireDateAfterOrderByCreateDateDesc(types, now);
    }

    @Override
    public Optional<Notice> findFirstByTypeOrderByCreateDateDesc(NoticeType type) {
        return noticeRepository.findFirstByTypeOrderByCreateDateDesc(type);
    }

    @Override
    public Notice save(Notice entity) {
        return noticeRepository.save(entity);
    }

    @Override
    public NoticeListResponse getList(NoticeListRequest request) {
        return noticeAdvanceRepository.getList(request);
    }

    @Override
    public NoticePublicListResponse getPublicList(NoticePublicListRequest request) {
        return noticeAdvanceRepository.getPublicList(request);
    }

    @Override
    public Optional<Notice> findCurrentOrUpcomingMaintenance(DeviceType targetOs, LocalDateTime now) {
        return noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(targetOs, now);
    }
}
