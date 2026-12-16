package com.yeogong.demo.genre;

import com.yeogong.demo.performance.dto.Genre;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.Arrays;

@Schema(description = "공연 장르 (창작자가 등록 시 선택하는 표준 장르 분류). " +
        "KOPIS 연동 공연은 KOPIS 자체 장르(Genre)를 fromKopisGenre()로 매핑해 채운다. " +
        "FESTIVAL은 KOPIS 장르에 대응값이 없어 크리에이터 등록 시에만 선택 가능하다.")
@Getter
public enum GenreType {

    PLAY("연극"),
    MUSICAL("뮤지컬"),
    CHILDREN_FAMILY("아동가족극"),
    EXPERIMENTAL("실험창작극"),
    SCHOOL("학교공연"),
    FESTIVAL("페스티벌"),
    CLASSICAL("클래식"),
    KOREAN_TRADITIONAL("국악"),
    POPULAR_MUSIC("대중음악"),
    DANCE("무용"),
    CIRCUS_MAGIC("서커스/마술"),
    COMPLEX("복합"),
    FREE("무료공연"),
    DAEHAKRO("대학로공연");

    private final String koreanName;

    GenreType(String koreanName) {
        this.koreanName = koreanName;
    }

    public static GenreType fromKopisGenre(Genre kopisGenre) {
        return switch (kopisGenre) {
            case GGGA -> MUSICAL;
            case KID -> CHILDREN_FAMILY;
            case AAAA -> PLAY;
            case CCCA -> CLASSICAL;
            case CCCC -> KOREAN_TRADITIONAL;
            case CCCD -> POPULAR_MUSIC;
            case BBBC, BBBE -> DANCE;
            case EEEB -> CIRCUS_MAGIC;
            case EEEA -> COMPLEX;
            default -> throw new IllegalArgumentException("No GenreType mapping for: " + kopisGenre);
        };
    }

    public static GenreType fromKoreanName(String name) {
        return Arrays.stream(values())
                .filter(g -> g.koreanName.equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown genre: " + name));
    }
}
