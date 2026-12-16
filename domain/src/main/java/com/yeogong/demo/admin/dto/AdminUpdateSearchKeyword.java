package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Schema(description = "검색어 키워드 업데이트 요청")
@NoArgsConstructor
@Getter
public class AdminUpdateSearchKeyword {

    @Schema(
            description = """
                    KeywordType → 키워드 목록 맵.
                    전달한 목록이 해당 타입의 **최종 활성 상태**가 됩니다.
                    - 기존에 있던 키워드가 목록에서 빠지면 soft delete
                    - 새로 추가된 키워드는 DB 저장(이전에 삭제된 적 있으면 restore) 후 Redis 반영
                    - 모든 타입은 허용값(아래 참고)만 입력 가능하며, 그 외 값을 넣으면 요청 전체가 거부됩니다.
                    - 값은 대소문자·철자를 아래 허용값과 **완전히 동일하게** 입력해야 합니다 \
                    ("musical"처럼 대소문자가 다르거나 앞뒤 공백이 섞여도 거부됩니다).

                    **타입별 허용값**
                    - GENRE: PLAY·MUSICAL·CHILDREN_FAMILY·SCHOOL·FESTIVAL·DAEHAKRO (GenreType, 대학로 포함)
                    - OVERSEA: US·GB·EU·ETC (CountryTag)
                    - FREE: 무료 — 이 값 하나만 사용
                    """,
            example = """
                    {
                      "GENRE": ["MUSICAL", "PLAY", "CHILDREN_FAMILY", "DAEHAKRO"],
                      "FREE": ["무료"],
                      "OVERSEA": ["US", "GB", "EU", "ETC"]
                    }
                    """
    )
    private Map<KeywordType, List<String>> keywords;
}
