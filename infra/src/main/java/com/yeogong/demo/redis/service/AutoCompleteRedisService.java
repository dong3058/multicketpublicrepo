package com.yeogong.demo.redis.service;

import com.yeogong.demo.performance.port.AutoCompleteIndex;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.keyword.SearchKeywordCacheService;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import redis.clients.jedis.exceptions.JedisDataException;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class AutoCompleteRedisService implements AutoCompleteIndex {

    private final AutoCompleteRedisRepo autoCompleteRedisRepo;
    private final AdvancePerformanceRepository advancePerformanceRepository;
    private final OverseaAdvanceRepository overseaAdvanceRepository;
    private final SearchKeywordCacheService searchKeywordCacheService;
    private final AutoCompleteIndexSuffixTrieUpgrader autoCompleteIndexSuffixTrieUpgrader;

    /** 국내 공연 등록/수정 시점에 실시간 반영하는 경로 — 해외 공연은 아직 야간 배치({@link #uploadAutoCompleteData()})로만 갱신된다. */
    @Override
    public void upsert(String id, String title, String venue, PerformanceType performanceType) {
        try {
            autoCompleteRedisRepo.save(AutoCompleteDocument.from(new AutoCompleteData(id, title, venue, performanceType)));
            log.debug("AutoComplete upsert: id={}, title={}, performanceType={}", id, title, performanceType);
        } catch (Exception e) {
            log.error("AutoComplete Redis upsert 실패: id={}, {}", id, e.getMessage());
        }
    }

    /** id만으로는 국내/해외 데이터가 같은 Redis 문서 키로 충돌할 수 있어, performanceType까지 합성 키로 사용한다. */
    @Override
    public void remove(String id, PerformanceType performanceType) {
        try {
            autoCompleteRedisRepo.deleteById(id + "_" + performanceType);
            log.debug("AutoComplete remove: id={}, performanceType={}", id, performanceType);
        } catch (Exception e) {
            log.error("AutoComplete Redis 삭제 실패: id={}, {}", id, e.getMessage());
        }
    }

    /** 여러 공연을 한 번에 지운다(회원 탈퇴 후처리처럼 이미 MQ 컨슈머 안에서 공연 여러 건을 정리하는 경로용). */
    @Override
    public void removeAll(Collection<String> ids, PerformanceType performanceType) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            autoCompleteRedisRepo.deleteAllById(ids.stream().map(id -> id + "_" + performanceType).toList());
            log.debug("AutoComplete bulk remove: count={}, performanceType={}", ids.size(), performanceType);
        } catch (Exception e) {
            log.error("AutoComplete Redis 일괄 삭제 실패: count={}, {}", ids.size(), e.getMessage());
        }
    }

    // @PostConstruct로 돌리면 redis-om-spring(1.0.7)이 keyspace→엔티티 매핑을 등록하기 전이라 findAll()/deleteAll()이
    // 인덱스 이름을 못 찾고 라이브러리 기본값 "Idx"로 FT.SEARCH 한다. 기동 완료 후(ApplicationReadyEvent)에 돌린다.
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 0 0 * * *")
    @Override
    public void uploadAutoCompleteData() {
        try {
            log.info("AutoComplete Redis 업로드 시작");
            autoCompleteIndexSuffixTrieUpgrader.ensureIndex();

            List<AutoCompleteDocument> checkList = autoCompleteRedisRepo.findAll();
            if (!checkList.isEmpty()) {
                autoCompleteRedisRepo.deleteAll();
            }

            List<AutoCompleteData> dataList = advancePerformanceRepository.findAllForAutoComplete();
            autoCompleteRedisRepo.saveAll(dataList.stream().map(AutoCompleteDocument::from).toList());
            log.info("AutoComplete Redis 업로드 완료: {}건", dataList.size());

            List<AutoCompleteData> overseaDataList = overseaAdvanceRepository.findAllForAutoComplete();
            autoCompleteRedisRepo.saveAll(overseaDataList.stream().map(AutoCompleteDocument::from).toList());
            log.info("OverseaAutoComplete Redis 업로드 완료: {}건", overseaDataList.size());

            syncOverseaCountryKeywords();
        } catch (Exception e) {
            log.error("AutoComplete Redis 업로드 실패: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * 해외 공연 데이터가 바뀌었으므로 검색어 L1 캐시를 비운다 — OVERSEA 키워드(상위 3개국 + "etc")는
     * {@link SearchKeywordCacheService}가 다음 조회 때 다시 계산한다. 이 배치는 인스턴스마다 돌기 때문에
     * 각 인스턴스가 자기 L1 캐시를 비운다.
     */
    private void syncOverseaCountryKeywords() {
        searchKeywordCacheService.invalidate();
        log.info("해외 공연 갱신 후 검색어 L1 캐시 무효화");
    }

    @Override
    public List<AutoCompleteData> search(String normalizedWord, PerformanceType performanceType) {
        List<AutoCompleteDocument> documents;
        try {
            documents = performanceType == null
                    ? autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(normalizedWord, normalizedWord)
                    : autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearchAndPerformanceType(normalizedWord, normalizedWord, performanceType);
        } catch (DataAccessException | JedisDataException e) {
            // 호출부(PerformanceService.autoComplete)가 normalizeForSearch로 예약 문자를 다 걸러내도 예상 못한
            // 조합이 있을 수 있어 방어적으로 남겨둔 안전망이다. 자동완성은 검색 UX 보조 기능이라 500 에러로 터뜨리기보다
            // 결과 없음으로 처리한다. 레포지토리가 Spring Data 프록시라 JedisDataException은 보통 DataAccessException
            // (InvalidDataAccessApiUsageException)으로 감싸져 올라오므로 가장 안쪽 원인 메시지로 판단한다.
            // ACL/BUSY/NOSCRIPT 등 syntax error가 아닌 예외는 숨기면 안 되는 설정/운영 문제라 그대로 재던진다.
            String message = NestedExceptionUtils.getMostSpecificCause(e).getMessage();
            if (message == null || !message.contains("Syntax error")) {
                throw e;
            }
            log.warn("RediSearch 자동완성 쿼리 문법 오류 - normalizedWord: {}", normalizedWord, e);
            return Collections.emptyList();
        }
        return documents.stream().map(AutoCompleteDocument::toData).toList();
    }
}
