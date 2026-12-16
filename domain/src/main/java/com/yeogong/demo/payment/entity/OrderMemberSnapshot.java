package com.yeogong.demo.payment.entity;

import com.yeogong.demo.userlog.metadata.StringListConverter;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.dto.Region;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.List;

@Entity
@Table(name = "order_member_snapshot")
@Getter
@NoArgsConstructor
public class OrderMemberSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", unique = true, nullable = false)
    private Order order;

    private Long age;

    @Enumerated(EnumType.STRING)
    private Gender gender;

    @Enumerated(EnumType.STRING)
    private Region region;

    // StringListConverter가 List<String>을 문자열(JSON 텍스트)로 바꿔주고,
    // @JdbcTypeCode(SqlTypes.JSON)이 그 문자열을 실제 json 컬럼에 맞는 JDBC 타입으로 바인딩한다 —
    // 이게 없으면 Hibernate가 varchar로 바인딩해서 Postgres가 타입 불일치로 INSERT를 거부한다.
    @Convert(converter = StringListConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private List<String> genres;

    public static OrderMemberSnapshot of(Order order, Member member) {
        OrderMemberSnapshot s = new OrderMemberSnapshot();
        s.order = order;
        s.gender = member.getGender();
        s.region = member.getRegion();
        s.genres = member.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType().name())
                .toList();
        if (member.getYear() != null && member.getMonth() != null && member.getDay() != null) {
            LocalDate now = LocalDate.now();
            int age = now.getYear() - member.getYear();
            if (now.getMonthValue() < member.getMonth() ||
                    (now.getMonthValue() == member.getMonth() && now.getDayOfMonth() < member.getDay())) {
                age--;
            }
            s.age = (long) age;
        }
        return s;
    }
}
