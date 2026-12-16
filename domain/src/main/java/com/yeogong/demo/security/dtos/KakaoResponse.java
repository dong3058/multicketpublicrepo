package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public class KakaoResponse implements OAuth2Response{
    private final Map<String, Object> kakaoAccount;
    private final Map<String, Object> profile;
    private final String providerId;
    public KakaoResponse(Map<String, Object> attributes) {
        this.kakaoAccount = (Map<String, Object>) attributes.get("kakao_account");
        this.providerId=String.valueOf(attributes.get("id"));
        this.profile = kakaoAccount != null
                ? (Map<String, Object>) kakaoAccount.get("profile")
                : null;
    }

    @Override
    public LoginType getProvider() {
        return LoginType.KAKAO;
    }

    @Override
    public String getEmail() {
        return kakaoAccount != null ? (String) kakaoAccount.get("email") : null;
    }

    @Override
    public String getNickName() {
        // "name"은 실명, 닉네임은 profile 안에 있음
        return profile != null ? (String) profile.get("nickname") : UUID.randomUUID().toString();
    }

    @Override
    public Gender getGender() {
        return Gender.NONE;
    }

    @Override
    public List<Integer> getBirthInfo() {
        return List.of();
    }

    @Override
    public String getProfileUrl() {
        // profile은 Map이므로 한 단계 더 내려가야 함
        // THUMBNAIL IMAGE URL로 나중에 바꿀지도?
        return profile != null ? (String) profile.get("profile_image_url") : null;
    }

    @Override
    public String getProviderId() {
        return this.providerId;
    }
}
