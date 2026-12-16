package com.yeogong.demo.member.domain.entity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.performance.dto.Region;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * MemberCacheRefresher / JwtAuthFilter.getMemberInfo()가 실제로 사용하는 것과 동일한
 * ObjectMapper 설정({@link com.yeogong.demo.config.UtilityConfig#objectMapper()} — JavaTimeModule +
 * WRITE_DATES_AS_TIMESTAMPS 비활성)으로 Member를 JSON round-trip시켜, genreAssociations(GenreEntity →
 * GenreType enum)와 나머지 @Enumerated 필드들이 캐시 저장/조회 과정에서 손실·예외 없이 오가는지 검증한다.
 */
class MemberJsonRoundTripTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Nested
    @DisplayName("genreAssociations round-trip")
    class GenreAssociations {

        @Test
        @DisplayName("관심 장르가 설정된 회원은 genreAssociations의 genre.genreType이 순서·값 그대로 역직렬화된다")
        void roundTrip_preservesGenreTypesInOrder() throws Exception {
            Member member = buildMember(1L, Gender.MALE, LoginType.LOCAL, MemberType.AUDIENCE,
                    MemberStatus.COMPLETE, EmailWhiteList.NONE);
            attachGenre(member, 100L, GenreType.MUSICAL);
            attachGenre(member, 101L, GenreType.PLAY);
            attachGenre(member, 102L, GenreType.CHILDREN_FAMILY);

            Member result = roundTrip(member);

            assertThat(result.getGenreAssociations())
                    .extracting(ga -> ga.getGenre().getGenreType())
                    .containsExactly(GenreType.MUSICAL, GenreType.PLAY, GenreType.CHILDREN_FAMILY);
            assertThat(result.getGenreAssociations())
                    .extracting(ga -> ga.getGenre().getId())
                    .containsExactly(100L, 101L, 102L);
        }

        @Test
        @DisplayName("genreAssociations가 빈 리스트인 회원은 역직렬화 후에도 빈 리스트다 (null이 아님)")
        void roundTrip_emptyGenreAssociations_staysEmptyList() throws Exception {
            Member member = buildMember(2L, Gender.FEMALE, LoginType.KAKAO, MemberType.CREATOR,
                    MemberStatus.COMPLETE, EmailWhiteList.NONE);

            Member result = roundTrip(member);

            assertThat(result.getGenreAssociations()).isNotNull().isEmpty();
        }

        @Test
        @DisplayName("GenreAssociation의 performance/member 역참조는 @JsonIgnore로 직렬화에서 빠져 순환참조 없이 역직렬화되고, 역직렬화된 값도 null이다")
        void roundTrip_backReferencesAreExcluded() throws Exception {
            Member member = buildMember(3L, Gender.MALE, LoginType.LOCAL, MemberType.AUDIENCE,
                    MemberStatus.COMPLETE, EmailWhiteList.NONE);
            attachGenre(member, 200L, GenreType.SCHOOL);

            String json = objectMapper.writeValueAsString(member);

            // 순환참조가 직렬화됐다면 genreAssociations 배열 원소 안에 "member" 키가 다시 나타난다.
            assertThat(json).doesNotContain("\"member\":{");
            assertThat(json).doesNotContain("\"performance\":{");

            Member result = objectMapper.readValue(json, Member.class);
            assertThat(result.getGenreAssociations()).hasSize(1);
            assertThat(result.getGenreAssociations().get(0).getMember()).isNull();
            assertThat(result.getGenreAssociations().get(0).getPerformance()).isNull();
        }
    }

    @Nested
    @DisplayName("enum 필드 round-trip")
    class EnumFields {

        @Test
        @DisplayName("@Enumerated 필드들(gender/loginType/memberType/memberStatus/emailWhiteList)이 이름 그대로 역직렬화된다")
        void roundTrip_preservesAllEnumFields() throws Exception {
            Member member = buildMember(4L, Gender.FEMALE, LoginType.NAVER, MemberType.MASTER,
                    MemberStatus.FROZEN, EmailWhiteList.test);

            Member result = roundTrip(member);

            assertThat(result.getGender()).isEqualTo(Gender.FEMALE);
            assertThat(result.getLoginType()).isEqualTo(LoginType.NAVER);
            assertThat(result.getMemberType()).isEqualTo(MemberType.MASTER);
            assertThat(result.getMemberStatus()).isEqualTo(MemberStatus.FROZEN);
            assertThat(result.getEmailWhiteList()).isEqualTo(EmailWhiteList.test);
        }

        @Test
        @DisplayName("region(enum) 도 역직렬화된다")
        void roundTrip_preservesRegionEnum() throws Exception {
            Member member = buildMember(5L, Gender.MALE, LoginType.GOOGLE, MemberType.AUDIENCE,
                    MemberStatus.COMPLETE, EmailWhiteList.NONE);
            ReflectionTestUtils.setField(member, "region", Region.SEOUL);

            Member result = roundTrip(member);

            assertThat(result.getRegion()).isEqualTo(Region.SEOUL);
        }

        @Test
        @DisplayName("region이 null(선호 지역 미설정)이어도 예외 없이 null로 역직렬화된다")
        void roundTrip_nullRegion_doesNotThrowAndStaysNull() throws Exception {
            Member member = buildMember(9L, Gender.MALE, LoginType.GOOGLE, MemberType.AUDIENCE,
                    MemberStatus.COMPLETE, EmailWhiteList.NONE);
            // region은 기본값이 null (buildMember에서 설정하지 않음)

            String json = objectMapper.writeValueAsString(member);
            assertThat(json).contains("\"region\":null");

            assertThatCode(() -> objectMapper.readValue(json, Member.class)).doesNotThrowAnyException();
            Member result = roundTrip(member);
            assertThat(result.getRegion()).isNull();
        }

        @Test
        @DisplayName("memberStatus=DELETED여도 isDeleted() 파생 필드가 JSON에 섞이지 않아 역직렬화가 실패하지 않는다")
        void roundTrip_deletedMember_doesNotLeakDerivedField() throws Exception {
            Member member = buildMember(6L, Gender.MALE, LoginType.LOCAL, MemberType.AUDIENCE,
                    MemberStatus.DELETED, EmailWhiteList.NONE);

            String json = objectMapper.writeValueAsString(member);
            assertThat(json).doesNotContain("\"deleted\"");

            assertThatCode(() -> objectMapper.readValue(json, Member.class)).doesNotThrowAnyException();
            Member result = objectMapper.readValue(json, Member.class);
            assertThat(result.getMemberStatus()).isEqualTo(MemberStatus.DELETED);
            assertThat(result.isDeleted()).isTrue();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    private Member roundTrip(Member member) throws Exception {
        String json = objectMapper.writeValueAsString(member);
        return objectMapper.readValue(json, Member.class);
    }

    private Member buildMember(Long id, Gender gender, LoginType loginType, MemberType memberType,
                                MemberStatus memberStatus, EmailWhiteList emailWhiteList) {
        Member member = Member.builder()
                .email("test" + id + "@test.com")
                .nickName("테스터" + id)
                .gender(gender)
                .loginType(loginType)
                .memberType(memberType)
                .memberStatus(memberStatus)
                .emailWhiteList(emailWhiteList)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }

    private void attachGenre(Member member, Long genreId, GenreType genreType) {
        GenreEntity genre = GenreEntity.of(genreType);
        ReflectionTestUtils.setField(genre, "id", genreId);
        member.getGenreAssociations().add(GenreAssociation.forMember(member, genre));
    }
}
