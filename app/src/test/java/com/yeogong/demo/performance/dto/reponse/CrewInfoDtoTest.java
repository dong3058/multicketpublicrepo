package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.dto.CastStaff;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * task.md 4·5·6번 — cast/staff·role 둘 다 응답에 담기고(사용 여부는 client 판단), 노출 순서는
 * cast 그룹 전체가 staff 그룹보다 먼저 오고 각 그룹 안에서는 입력 순서(orderIndex)를 따른다.
 */
class CrewInfoDtoTest {

    @Test
    @DisplayName("from — crewId·castStaff·role 모두 응답에 담긴다")
    void from_carriesCrewIdCastStaffAndRole() {
        CrewInfo crew = CrewInfo.builder()
                .name("홍길동")
                .profileImage("https://cdn.example.com/crew.jpg")
                .castStaff(CastStaff.CAST)
                .role("주연")
                .orderIndex(0)
                .build();
        org.springframework.test.util.ReflectionTestUtils.setField(crew, "id", 7L);

        CrewInfoDto dto = CrewInfoDto.from(crew);

        assertThat(dto.getCrewId()).isEqualTo(7L);
        assertThat(dto.getName()).isEqualTo("홍길동");
        assertThat(dto.getImgUrl()).isEqualTo("https://cdn.example.com/crew.jpg");
        assertThat(dto.getCastStaff()).isEqualTo(CastStaff.CAST);
        assertThat(dto.getRole()).isEqualTo("주연");
    }

    @Test
    @DisplayName("listFrom — task.md 6번 예시: cast(1,3)·staff(2,4) 입력 시 a→b→c→d(=1→3→2→4) 순으로 노출된다")
    void listFrom_castBeforeStaff_orderedByOrderIndexWithinGroup() {
        CrewInfo a = crew("a", CastStaff.CAST, 1);
        CrewInfo b = crew("b", CastStaff.CAST, 3);
        CrewInfo c = crew("c", CastStaff.STAFF, 2);
        CrewInfo d = crew("d", CastStaff.STAFF, 4);

        // 저장 순서(=DB에서 읽혀오는 순서)는 입력 순서와 무관하게 뒤섞여 있을 수 있다.
        List<CrewInfoDto> result = CrewInfoDto.listFrom(List.of(d, a, c, b));

        assertThat(result).extracting(CrewInfoDto::getName)
                .containsExactly("a", "b", "c", "d");
    }

    @Test
    @DisplayName("listFrom — 같은 그룹 안에서는 orderIndex 오름차순이다")
    void listFrom_sameGroup_sortedByOrderIndexAscending() {
        CrewInfo staff1 = crew("staff-9", CastStaff.STAFF, 9);
        CrewInfo staff2 = crew("staff-1", CastStaff.STAFF, 1);

        List<CrewInfoDto> result = CrewInfoDto.listFrom(List.of(staff1, staff2));

        assertThat(result).extracting(CrewInfoDto::getName)
                .containsExactly("staff-1", "staff-9");
    }

    private CrewInfo crew(String name, CastStaff castStaff, int orderIndex) {
        return CrewInfo.builder()
                .name(name)
                .castStaff(castStaff)
                .orderIndex(orderIndex)
                .build();
    }
}
