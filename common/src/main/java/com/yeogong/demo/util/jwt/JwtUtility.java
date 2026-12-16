package com.yeogong.demo.util.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.util.Date;

import static com.yeogong.demo.util.jwt.TokenEnum.TOKEN_PREFIX;

@Component
@Slf4j
public class JwtUtility {
    @Value("${jwt.secret-key}")
    private String signKey;

    @Value("${jwt.issuer}")
    private String issuer;

    private String makeToken(Long memberId, TokenEnum tokenCategory
            , Date date, Duration duration){
        return Jwts.builder()
                .issuer(issuer)
                .issuedAt(date)
                .expiration(new Date(date.getTime()+duration.toMillis()))
                .claim("id",memberId)
                .claim("category",tokenCategory.getValue())
                .signWith(getSignKey())
                .compact();
    }
    public  String genRefreshToken(Long memberId){
        return makeToken(memberId, TokenEnum.REFRESH,new Date(),Duration.ofDays(30L));
    }
    public  String genAccessToken(Long memberId){
        return makeToken(memberId, TokenEnum.ACCESS,new Date(),Duration.ofDays(1L));
    }

    private SecretKey getSignKey(){
        return Keys.hmacShaKeyFor(Decoders.BASE64URL.decode(signKey));
    }


    private Claims getClaimsFromToken(String token){
        Jws<Claims> claims= Jwts.parser()
                .verifyWith(getSignKey()).build().parseSignedClaims(token);
        return claims.getPayload();
    }

    public Claims getClaims(String token){
        try{
            return getClaimsFromToken(token);
        }
        catch (ExpiredJwtException e){
            return e.getClaims();
        }
    }
    public boolean isExpire(String token){
        try {
            return Jwts.parser().verifyWith(getSignKey()).build().parseSignedClaims(token)
                    .getPayload().getExpiration().before(new Date());
        } catch (ExpiredJwtException e) {
            log.info("expire msg:{}",e.getMessage());
            return true;
        }
    }
    public Boolean validToken(String token){
        try{
            Claims claims=getClaims(token);
            return true;
        }
        catch (ExpiredJwtException e) {
            log.info("error:{}",e.getMessage());
            return true;
        }
        catch (Exception e){
            log.info("Exception:{}",e.getMessage());
            return false;
        }
    }
    public String getTokenFromHeader(String authorizationHeader){
        if(authorizationHeader!=null&&authorizationHeader.startsWith(TOKEN_PREFIX.getValue())){
            return authorizationHeader.replace(TOKEN_PREFIX.getValue(),"");
        }
        return null;
    }

    /**
     * access/refresh 토큰이 구조상 완전히 동일한 클레임(id, exp 등)만 갖고 있어, category 클레임을
     * 검증하지 않으면 refresh 토큰을 access 토큰 자리에(혹은 그 반대로) 그대로 밀어넣어도 서명 검증만
     * 통과하면 받아들여지는 문제가 있었다(task.md 8번 정리 과정에서 발견). 만료된 토큰이라도 category
     * 자체는 확인 가능해야 하므로 {@link #getClaims(String)}(만료를 관대하게 보는 버전)를 쓴다.
     */
    public boolean isCategory(String token, TokenEnum expected){
        Claims claims = getClaims(token);
        return expected.getValue().equals(claims.get("category", String.class));
    }
}
