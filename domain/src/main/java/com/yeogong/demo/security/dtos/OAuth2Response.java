package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;

import java.util.List;

public interface OAuth2Response {
    LoginType getProvider();
    String getEmail();
    String getNickName();
    Gender getGender();
    List<Integer> getBirthInfo();
    String getProfileUrl();
    String getProviderId();
}
