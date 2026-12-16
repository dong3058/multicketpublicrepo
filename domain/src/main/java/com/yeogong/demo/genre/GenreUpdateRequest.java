package com.yeogong.demo.genre;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "장르 변경 요청 (추가/삭제를 따로 지정). 기존 목록에서 삭제 후 추가를 적용한 " +
        "최종 장르 수가 3개를 초과하면 요청이 거부된다.")
public class GenreUpdateRequest {

    @Schema(description = "추가할 장르 목록. 클래식/국악/대중음악/무용/서커스·마술/복합·실험창작극(EXPERIMENTAL)과 무료(FREE)는 추가할 수 없으며 보내면 400. FREE는 티켓 최저가가 0원이면 서버가 자동으로 붙이고 아니면 뗀다", example = "[\"MUSICAL\"]")
    private List<GenreType> addGenres;

    @Schema(description = "삭제할 장르 목록", example = "[\"PLAY\"]")
    private List<GenreType> deleteGenres;

    public List<GenreType> safeAddGenres() {
        return addGenres != null ? addGenres : List.of();
    }

    public List<GenreType> safeDeleteGenres() {
        return deleteGenres != null ? deleteGenres : List.of();
    }
}
