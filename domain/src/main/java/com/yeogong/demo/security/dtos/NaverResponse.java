package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NaverResponse implements OAuth2Response{

    private final Map<String, Object> attributes;

    public NaverResponse(Map<String, Object> attributes) {
        // 네이버는 "response" 키 안에 실제 데이터가 있음
        this.attributes = (Map<String, Object>) attributes.get("response");
    }

    @Override
    public LoginType getProvider() {
        return LoginType.NAVER;
    }

    @Override
    public String getEmail() {
        return (String) attributes.get("email");
    }

    @Override
    public String getNickName() {
        return (String) attributes.get("nickname")!=null? (String) attributes.get("nickname")
                :UUID.randomUUID().toString();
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
        return (String) attributes.get("profile_image");
    }

    @Override
    public String getProviderId() {
        return (String) attributes.get("id");
    }
}
