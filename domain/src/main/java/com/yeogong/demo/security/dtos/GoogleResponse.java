package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class GoogleResponse implements OAuth2Response {
    private final Map<String, Object> attributes;

    public GoogleResponse(Map<String, Object> attrs) {
        this.attributes = attrs;
    }

    @Override
    public LoginType getProvider() {
        return LoginType.GOOGLE;
    }

    @Override
    public String getEmail() {
        return (String) attributes.get("email");
    }

    @Override
    public String getNickName() {
        return attributes.get("name") != null ? (String) attributes.get("name") : UUID.randomUUID().toString();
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
        return (String) attributes.get("picture");
    }

    @Override
    public String getProviderId() {
        return (String) attributes.get("sub");
    }
}
