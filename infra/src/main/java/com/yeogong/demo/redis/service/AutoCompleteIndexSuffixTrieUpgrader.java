package com.yeogong.demo.redis.service;

import com.redis.om.spring.client.RedisModulesClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import redis.clients.jedis.search.FTCreateParams;
import redis.clients.jedis.search.IndexDataType;
import redis.clients.jedis.search.RediSearchCommands;
import redis.clients.jedis.search.schemafields.SchemaField;
import redis.clients.jedis.search.schemafields.TagField;
import redis.clients.jedis.search.schemafields.TextField;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * redis-om-spring 1.0.7은 {@code @Searchable}에 {@code withSuffixTrie} 옵션이 없어서(바이트코드로
 * 확인 — {@code RediSearchIndexer}가 {@code weight}/{@code sortable}/{@code noStem}만 호출하고
 * Jedis {@code TextField.withSuffixTrie()}는 전혀 호출하지 않음), {@code @Document}가 자동 생성하는
 * {@code autoCompleteDataIdx}에는 WITHSUFFIXTRIE가 안 걸린다. 그래서 인덱스 스키마가 기대와 다르면
 * 직접 FT.DROPINDEX + FT.CREATE로 교체한다.
 *
 * <p>{@link AutoCompleteRedisService#uploadAutoCompleteData()}가 시작할 때마다(기동 완료 시 + 매일 자정)
 * 호출한다. redis-om-spring의 자동 인덱스 생성은 앱 기동 시에만 일어나서, 앱이 떠 있는 동안 redis
 * 컨테이너만 새로 만들어지면 인덱스가 없는 채로 남는다 — 자정 배치에서도 확인하면 늦어도 다음 자정에
 * 스스로 복구된다. redis-om보다 먼저 만들든 나중에 교체하든 결과가 같다(redis-om은 이미 있는
 * 인덱스에 대한 FT.CREATE 실패를 무시하고 넘어간다 — MONITOR로 확인).
 *
 * <p>{@code FT.DROPINDEX}(DD 옵션 없음)는 인덱스 메타데이터만 지우고 실제 JSON 문서(
 * {@code autoCompleteData:*})는 그대로 둔다 — 재생성된 인덱스가 그 문서들을 백그라운드로 다시
 * 스캔해 채운다(FT.CREATE의 기본 동작, SKIPINITIALSCAN을 안 줬으므로). 그래서 자동완성 데이터가
 * 비는 공백 없이 스키마만 바뀐다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoCompleteIndexSuffixTrieUpgrader {

    private static final String INDEX_NAME = "autoCompleteDataIdx";
    private static final String KEY_PREFIX = "autoCompleteData:";

    /** 필드명 → FT.INFO에 반드시 있어야 하는 토큰. buildSchema()와 같이 고쳐야 한다(가중치는 비교하지 않음). */
    private static final Map<String, Set<String>> EXPECTED_FIELDS = Map.of(
            "titleNoSpace", Set.of("TEXT", "NOSTEM", "WITHSUFFIXTRIE"),
            "venueNoSpace", Set.of("TEXT", "NOSTEM", "WITHSUFFIXTRIE"),
            "performanceType", Set.of("TAG"),
            "id", Set.of("TAG"));

    private final RedisModulesClient redisModulesClient;

    public void ensureIndex() {
        RediSearchCommands search = redisModulesClient.clientForSearch();

        Set<String> indexes = search.ftList();
        if (indexes.contains(INDEX_NAME) && schemaUpToDate(search)) {
            log.debug("{} 인덱스 스키마가 최신이라 그대로 둔다", INDEX_NAME);
            return;
        }

        if (indexes.contains(INDEX_NAME)) {
            log.info("{} 인덱스 스키마가 기대와 달라 드랍 후 재생성한다 (문서는 유지, 백그라운드 재색인됨)", INDEX_NAME);
            search.ftDropIndex(INDEX_NAME); // DD 없음 — autoCompleteData:* 문서는 그대로 둔다
        } else {
            log.info("{} 인덱스가 없어 새로 생성한다", INDEX_NAME);
        }

        search.ftCreate(INDEX_NAME,
                FTCreateParams.createParams().on(IndexDataType.JSON).prefix(KEY_PREFIX),
                buildSchema());
    }

    /** ftInfo()의 attributes는 필드마다 [identifier, $.x, attribute, x, type, TEXT, WEIGHT, 5, NOSTEM,
     *  WITHSUFFIXTRIE] 같은 플랫 리스트다. 필드 이름 목록이 정확히 같고 각 필드에 필요한 토큰이 다 있으면 최신으로 본다. */
    private boolean schemaUpToDate(RediSearchCommands search) {
        List<?> attributes = (List<?>) search.ftInfo(INDEX_NAME).get("attributes");
        Map<String, List<String>> actual = new HashMap<>();
        for (Object attribute : attributes) {
            List<String> tokens = ((List<?>) attribute).stream().map(String::valueOf).toList();
            actual.put(tokens.get(tokens.indexOf("attribute") + 1), tokens);
        }
        return actual.keySet().equals(EXPECTED_FIELDS.keySet())
                && EXPECTED_FIELDS.entrySet().stream()
                        .allMatch(e -> actual.get(e.getKey()).containsAll(e.getValue()));
    }

    /** AutoCompleteData의 @Searchable/@Indexed 선언과 1:1로 맞춘 스키마 — 둘 중 하나를 고치면
     *  나머지(이 메서드, EXPECTED_FIELDS, AutoCompleteData)도 같이 고쳐야 한다. title/venue는 응답용
     *  원문이라 색인하지 않는다. */
    private List<SchemaField> buildSchema() {
        return List.of(
                TextField.of("$.titleNoSpace").as("titleNoSpace").weight(5.0).noStem().withSuffixTrie(),
                TextField.of("$.venueNoSpace").as("venueNoSpace").weight(0.5).noStem().withSuffixTrie(),
                TagField.of("$.performanceType").as("performanceType").separator('|'),
                TagField.of("$.id").as("id").separator('|')
        );
    }
}
