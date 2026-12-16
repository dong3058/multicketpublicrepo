package com.yeogong.demo.performance.festival.domain;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * KOPIS 축제 공연명에서 뽑은 축제명. KOPIS는 축제 단위 식별자를 주지 않아(축제 여부 Y/N뿐) 공연명 앞부분으로 묶는다.
 *
 * <p>규칙: 고유 축제명 예외(SPAF, ST-NOVA)를 먼저 보고, 없으면 공연명에서 가장 먼저 나오는 축제 키워드까지를 축제명으로
 * 쓴다(같은 위치면 긴 키워드 — festival이 fest보다 먼저). 앞쪽 "제N회"는 회차로 떼어낸다. 묶음 비교는 공백을 지우고
 * 영문을 소문자로 바꾼 {@link #normalized}로만 한다 — 뒷부분 일치 병합은 다른 축제를 합치는 경우만 있어 쓰지 않는다.</p>
 */
public record FestivalName(String displayName, String normalized, Integer roundNo) {

    private static final List<String> KEYWORDS =
            List.of("festival", "페스티벌", "연극잔치", "fest", "연극제", "프린지", "예술제", "페스타", "축제");

    private static final List<UniqueName> UNIQUE_NAMES = List.of(
            new UniqueName("spaf", "SPAF"),
            new UniqueName("stnova", "ST-NOVA"));

    private static final Pattern LEADING_BRACKET = Pattern.compile("^\\s*\\[[^\\]]*]\\s*");
    private static final Pattern ROUND = Pattern.compile("^제\\s*(\\d+)\\s*회\\s*");

    public static Optional<FestivalName> from(String title) {
        return locate(title).map(Located::name);
    }

    /**
     * 공연명의 축제명 부분(앞쪽 "제N회" 포함)을 {@code displayName}·{@code roundNo}로 바꾼 공연명. 앞쪽 [머리말]과 축제명
     * 뒤 작품명은 그대로 두고, 축제명을 못 뽑은 공연명은 축제명을 앞에 붙인다 — 바꾼 공연명에서 다시 뽑은 축제명이
     * {@code displayName}이 되어 묶음 키가 옮겨 간 카드와 같아진다.
     */
    public static String replaceName(String title, String displayName, Integer roundNo) {
        String source = title == null ? "" : title.strip();
        Matcher bracket = LEADING_BRACKET.matcher(source);
        boolean hasBracket = bracket.lookingAt();
        String head = hasBracket ? bracket.group().strip() : "";
        String body = hasBracket ? source.substring(bracket.end()) : source;

        String round = roundNo != null ? "제" + roundNo + "회" : "";
        String prefix = Stream.of(head, round, displayName)
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining(" "));

        int nameEnd = locate(source).map(Located::endInBody).orElse(0);
        if (nameEnd > 0) {
            // 축제명 바로 뒤 구분(", 작품명"·" - 작품명")을 원래 공연명대로 남긴다.
            return (prefix + body.substring(nameEnd)).strip();
        }
        Matcher leadingRound = ROUND.matcher(body);
        String rest = body.substring(leadingRound.lookingAt() ? leadingRound.end() : 0).strip();
        return rest.isEmpty() ? prefix : prefix + " " + rest;
    }

    /** 축제명과, 앞쪽 [머리말]을 뗀 본문에서 축제명이 끝나는 위치. 고유 축제명이 머리말 안에만 있으면 위치는 0이다. */
    private static Optional<Located> locate(String title) {
        if (title == null || title.isBlank()) {
            return Optional.empty();
        }
        String body = LEADING_BRACKET.matcher(title).replaceFirst("");
        Integer roundNo = parseRound(body);

        String compact = title.replaceAll("[\\s\\-]+", "").toLowerCase(Locale.ROOT);
        for (UniqueName unique : UNIQUE_NAMES) {
            if (compact.contains(unique.token())) {
                Matcher inBody = unique.pattern().matcher(body);
                return Optional.of(new Located(new FestivalName(unique.displayName(), unique.token(), roundNo),
                        inBody.find() ? inBody.end() : 0));
            }
        }

        String lower = body.toLowerCase(Locale.ROOT);
        int bestIndex = -1;
        String bestKeyword = null;
        for (String keyword : KEYWORDS) {
            int index = lower.indexOf(keyword);
            if (index < 0) {
                continue;
            }
            boolean earlier = bestIndex < 0 || index < bestIndex;
            boolean sameButLonger = index == bestIndex && keyword.length() > bestKeyword.length();
            if (earlier || sameButLonger) {
                bestIndex = index;
                bestKeyword = keyword;
            }
        }
        if (bestKeyword == null) {
            return Optional.empty();
        }

        int nameEnd = bestIndex + bestKeyword.length();
        String displayName = ROUND.matcher(body.substring(0, nameEnd).strip())
                .replaceFirst("")
                .strip();
        if (displayName.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Located(new FestivalName(displayName, normalize(displayName), roundNo), nameEnd));
    }

    /** 카드에 보일 이름 — 회차가 있으면 "제16회 서울미래연극제", 없으면 "2026 젊은연극제". */
    public static String label(String displayName, Integer roundNo, int year) {
        return roundNo != null ? "제" + roundNo + "회 " + displayName : year + " " + displayName;
    }

    private static Integer parseRound(String body) {
        Matcher matcher = ROUND.matcher(body.strip());
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    private static String normalize(String name) {
        return name.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** {@code pattern}은 공연명 본문에서 고유 축제명 위치를 찾는 데 쓴다 — 비교와 같게 공백·하이픈·대소문자를 무시한다. */
    private record UniqueName(String token, String displayName, Pattern pattern) {

        private UniqueName(String token, String displayName) {
            this(token, displayName, Pattern.compile(token.chars()
                    .mapToObj(c -> Pattern.quote(String.valueOf((char) c)))
                    .collect(Collectors.joining("[\\s\\-]*")), Pattern.CASE_INSENSITIVE));
        }
    }

    private record Located(FestivalName name, int endInBody) {
    }
}
