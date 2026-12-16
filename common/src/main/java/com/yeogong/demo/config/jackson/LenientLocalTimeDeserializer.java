package com.yeogong.demo.config.jackson;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;

/**
 * task.md 2번 — {@code LocalTime} 요청 필드를 문자열("19:30" / "19:30:00")뿐 아니라
 * {@code {hour,minute,second,nano}} 객체 형태로도 받을 수 있게 한다.
 *
 * <p><b>왜</b> — {@code EnableDatePreviewScheduleRequest.time}처럼 앱 스펙 문서는 이 값을 객체
 * ({hour,minute,second,nano})로 보낸다고 되어 있는데, 잭슨(jackson-datatype-jsr310)의 기본
 * {@code LocalTime} 역직렬화는 ISO 문자열이나 숫자 배열([시,분,초,나노])만 허용하고 이 객체 형태는
 * 지원하지 않아, 클라이언트가 스펙대로 객체를 보내면 역직렬화 실패(400)로 이어질 수 있었다.
 * {@code LocalDate}/{@code LocalDateTime}은 처음부터 ISO 문자열로만 주고받아 왔고 이런 형태
 * 불일치가 보고된 적이 없어 손대지 않았다 — API마다 실제로 쓰는 시간 타입이 다르므로(날짜만,
 * 날짜+시각, 시각만) 문제가 확인된 {@code LocalTime}에만 좁혀 적용한다.</p>
 *
 * <p><b>어떻게</b> — 문자열/숫자배열은 기존과 동일하게 허용하고, 객체가 오면 hour/minute/second/nano
 * 필드를 각각 읽어 조립한다(second/nano는 생략 시 0). {@link com.yeogong.demo.config.UtilityConfig}의
 * {@code ObjectMapper} 빈에 {@code JavaTimeModule} 등록 이후 이 클래스를 등록해 기본 동작을
 * 덮어쓴다 — 앱 전체에서 {@code LocalTime} 요청 필드 하나로 통일된 동작을 보장하기 위해 필드별
 * {@code @JsonDeserialize} 대신 전역 등록을 택했다.</p>
 */
public class LenientLocalTimeDeserializer extends JsonDeserializer<LocalTime> {

    @Override
    public LocalTime deserialize(JsonParser p, DeserializationContext ctx) throws IOException {
        JsonToken token = p.currentToken();

        if (token == JsonToken.VALUE_NULL) {
            return null;
        }

        if (token == JsonToken.VALUE_STRING) {
            String text = p.getText().trim();
            if (text.isEmpty()) return null;
            try {
                return LocalTime.parse(text);
            } catch (DateTimeParseException e) {
                throw new IOException("LocalTime 형식이 올바르지 않습니다 (예: \"19:30:00\" 또는 \"19:30\"): " + text, e);
            }
        }

        if (token == JsonToken.START_ARRAY) {
            int hour = 0, minute = 0, second = 0, nano = 0;
            int index = 0;
            while (p.nextToken() != JsonToken.END_ARRAY) {
                int value = p.getIntValue();
                switch (index) {
                    case 0 -> hour = value;
                    case 1 -> minute = value;
                    case 2 -> second = value;
                    case 3 -> nano = value;
                    default -> { /* 5번째 이후 값은 무시 */ }
                }
                index++;
            }
            return LocalTime.of(hour, minute, second, nano);
        }

        if (token == JsonToken.START_OBJECT) {
            JsonNode node = p.readValueAsTree();
            int hour = intField(node, "hour");
            int minute = intField(node, "minute");
            int second = intField(node, "second");
            int nano = intField(node, "nano");
            return LocalTime.of(hour, minute, second, nano);
        }

        throw new IOException("LocalTime 값은 문자열(\"19:30:00\") 또는 {hour,minute,second,nano} 객체여야 합니다.");
    }

    private int intField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return (value == null || value.isNull()) ? 0 : value.asInt();
    }
}
