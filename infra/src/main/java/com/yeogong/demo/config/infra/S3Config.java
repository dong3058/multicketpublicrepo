package com.yeogong.demo.config.infra;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

@Configuration
public class S3Config {

    @Value("${spring.cloud.aws.credential.access-key}")
    private String accessKey;

    @Value("${spring.cloud.aws.credential.secret-key}")
    private String secretKey;

    @Value("${spring.cloud.aws.region}")
    private String region;

    // R2 S3 호환 API 엔드포인트. 계정 ID가 포함된 URL(https://<accountid>.r2.cloudflarestorage.com)이다.
    @Value("${spring.cloud.aws.s3.endpoint}")
    private String s3BucketUrl;

    @Bean
    public S3Presigner s3Presigner() {
        return S3Presigner.builder()
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)
                ))
                .region(Region.of(region))
                .endpointOverride(URI.create(s3BucketUrl))
                .build();
    }

    // 업로드 검증 큐 소비자가 업로드된 파일을 내려받는 동기 클라이언트. R2 계정 엔드포인트에 버킷을 경로로 붙이도록 path-style을 쓴다.
    @Bean(destroyMethod = "close")
    public S3Client s3Client() {
        return S3Client.builder()
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)
                ))
                .region(Region.of(region))
                .endpointOverride(URI.create(s3BucketUrl))
                .forcePathStyle(true)
                .build();
    }
}
