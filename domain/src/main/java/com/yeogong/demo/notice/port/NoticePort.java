package com.yeogong.demo.notice.port;

import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.userlog.domain.DeviceType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** notice 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.notice.adapter.NoticePersistenceAdapter}가 맡는다. */
public interface NoticePort {

    void delete(Notice entity);

    Optional<Notice> findById(Long id);

    List<Notice> findByTypeInAndExpireDateAfterOrderByCreateDateDesc(Collection<NoticeType> types, LocalDateTime now);

    Optional<Notice> findFirstByTypeOrderByCreateDateDesc(NoticeType type);

    Notice save(Notice entity);

    NoticeListResponse getList(NoticeListRequest request);

    NoticePublicListResponse getPublicList(NoticePublicListRequest request);

    Optional<Notice> findCurrentOrUpcomingMaintenance(DeviceType targetOs, LocalDateTime now);
}
