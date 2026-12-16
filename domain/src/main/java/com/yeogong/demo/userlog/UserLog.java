package com.yeogong.demo.userlog;

import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.userlog.metadata.MetaDataConverter;
import com.yeogong.demo.userlog.metadata.StringListConverter;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.dto.Region;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Entity
@RequiredArgsConstructor
@Getter
public class UserLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 유저 메타 정보 — Member FK 대신 직접 저장
    private Long age;
    @Enumerated(EnumType.STRING)
    private Gender gender;
    @Enumerated(EnumType.STRING)
    private Region region;
    // @JdbcTypeCode(SqlTypes.JSON) — StringListConverter가 만든 문자열을 json 컬럼에 맞는 JDBC
    // 타입으로 바인딩한다 (OrderMemberSnapshot.genres와 동일한 이유).
    @Convert(converter = StringListConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private List<String> genres;

    @Enumerated(value = EnumType.STRING)
    private DeviceType deviceType;
    @Enumerated(value = EnumType.STRING)
    private RefType refType;
    private Long refId;
    private LocalDateTime actAt;
    @Enumerated(value = EnumType.STRING)
    private ActionType actionType;

    // MetaDataConverter도 마찬가지로 문자열(JSON 텍스트)을 만들고, JdbcTypeCode가 json 컬럼에 맞게 바인딩한다.
    @Convert(converter = MetaDataConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private MetaData metaData;

    @Builder
    public UserLog(RefType refType, Long refId, LocalDateTime actAt, ActionType actionType) {
        this.refType = refType;
        this.refId = refId;
        this.actAt = actAt;
        this.actionType = actionType;
    }

    public void updateDeviceType(DeviceType deviceType) {
        this.deviceType = deviceType;
    }

    public void updateMemberInfo(Member member) {
        if (member == null) return;
        this.gender = member.getGender();
        this.region = member.getRegion();
        this.genres = member.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType().name())
                .toList();
        if (member.getYear() != null && member.getMonth() != null && member.getDay() != null) {
            LocalDate now = LocalDate.now();
            int age = now.getYear() - member.getYear();
            if (now.getMonthValue() < member.getMonth() ||
                    (now.getMonthValue() == member.getMonth() && now.getDayOfMonth() < member.getDay())) {
                age--;
            }
            this.age = (long) age;
        }
    }

    public void updateMetaData(MetaData metaData) {
        this.metaData = metaData;
    }
}
