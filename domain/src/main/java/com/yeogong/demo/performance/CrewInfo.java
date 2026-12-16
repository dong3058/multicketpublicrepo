package com.yeogong.demo.performance;

import com.yeogong.demo.performance.dto.CastStaff;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "crew_info")
@Getter
@NoArgsConstructor
public class CrewInfo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id")
    private Performance performance;
    private String name;
    private String profileImage;
    // task.md 4번 초안은 client 응답에서 숨기는 것이었으나, 이후 사용자 지시로 응답에 그대로
    // 포함하고 사용 여부는 client가 판단하도록 바꿨다 — cast가 staff보다 먼저 노출돼야 하는 정렬
    // 기준(task.md 6번)은 여전히 이 값에 의존한다.
    @Enumerated(EnumType.STRING)
    private CastStaff castStaff;
    // task.md 5번 — cast/staff와 별개로 client가 화면에 노출할 자유 텍스트 역할명. null 가능.
    private String role;
    // task.md 6번 — 창작자가 입력한 순서를 보존하기 위한 정렬 기준. 등록 시 요청 리스트의 인덱스로
    // 채워지고, 수정 시 기존 크루는 이 값을 건드리지 않으며 신규 크루만 이어서 채번된다.
    @Column(name = "order_index")
    private int orderIndex;

    @Builder
    public CrewInfo(Performance performance, String name,
                    String profileImage, CastStaff castStaff, String role, int orderIndex) {
        this.performance = performance;
        this.name = name;
        this.profileImage = profileImage;
        this.castStaff = castStaff;
        this.role = role;
        this.orderIndex = orderIndex;
    }

    public void update(String name, CastStaff castStaff, String role) {
        this.name = name;
        this.castStaff = castStaff;
        this.role = role;
    }

    public void updateProfileImage(String profileImage) {
        this.profileImage = profileImage;
    }
}
