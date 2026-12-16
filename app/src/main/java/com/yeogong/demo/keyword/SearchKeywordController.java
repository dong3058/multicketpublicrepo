package com.yeogong.demo.keyword;

import com.yeogong.demo.admin.dto.KeywordType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "Keyword", description = "검색 키워드 조회 API (인증 불필요)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/keyword")
public class SearchKeywordController {

    private final SearchKeywordService searchKeywordService;

    @Operation(
            summary = "전체 검색 키워드 조회",
            description = """
                    KeywordType별 활성 검색 키워드 목록을 반환합니다. 인증 없이 사용 가능합니다.

                    GENRE·OVERSEA는 그대로 필터 파라미터 값으로 쓸 수 있는 enum 상수명이고, \
                    FREE는 대응하는 enum이나 필터 파라미터 없이 화면에 보여주는 라벨입니다. \
                    값은 여기서 받은 그대로(대소문자·철자 동일하게) 사용해야 하며, 관리자가 갱신할 때도 \
                    마찬가지로 그대로 재사용해야 합니다.
                    - GENRE: PerformancePageRequest.genre(GenreType) 값 — 대학로도 여기의 DAEHAKRO(genre=DAEHAKRO)
                    - OVERSEA: FavoriteController의 countryTag(CountryTag) 값
                    - FREE: "무료" 하나뿐인 라벨. 클릭 시 PerformancePageRequest.price=0으로 공연을 \
                    조회하면 됩니다 (price는 "이 값 이하" 필터라 0으로 두면 무료 공연만 걸러집니다).
                    """
    )
    @ApiResponse(
            responseCode = "200",
            description = "조회 성공",
            content = @Content(
                    mediaType = "application/json",
                    // schema를 명시하지 않으면(예전 상태) springdoc이 반환 타입에서 스키마를 못 채우는
                    // 경우가 있어 계약 테스트가 이 응답을 스키마 미정의로 보고 건너뛰었다(task.md 4-5) —
                    // Map<KeywordType, List<String>>을 additionalProperties(문자열 배열)로 명시한다.
                    schema = @Schema(
                            type = "object",
                            description = "key: KeywordType(GENRE/OVERSEA/FREE), " +
                                    "value: 해당 타입의 활성 검색 키워드 문자열 목록",
                            additionalPropertiesSchema = String[].class
                    ),
                    examples = @ExampleObject(
                            value = """
                                    {
                                      "GENRE": ["MUSICAL", "PLAY", "DAEHAKRO"],
                                      "FREE": ["무료"],
                                      "OVERSEA": ["US", "GB", "EU", "ETC"]
                                    }
                                    """
                    )
            )
    )
    @GetMapping
    public ResponseEntity<Map<KeywordType, List<String>>> getAllKeywords() {
        return ResponseEntity.ok(searchKeywordService.getAllKeywords());
    }

}
