package com.yeogong.demo.config.infra;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

// FcmService는 이미 Optional<FirebaseMessaging>으로 이 빈이 없는 상태를 정상 처리한다(주석 참고).
// matchIfMissing=true라 dev/운영은 별도 설정 없이 그대로 켜지고, 로컬/CI 테스트 환경에서만
// firebase.enabled=false로 꺼서 firebase-service-account.json(gitignore 대상 실 크리덴셜) 없이도
// 컨텍스트가 기동되게 한다.
@ConditionalOnProperty(prefix = "firebase", name = "enabled", havingValue = "true", matchIfMissing = true)
@Configuration
public class FireBaseConfig {

    @Value("${firebase.config-path}")
    private String configPath;
    @Bean
    public FirebaseApp firebaseApp() throws IOException {
        Path path = Path.of(configPath);
        if (!Files.exists(path)) {
            throw new IllegalStateException("firebase 설정 파일을 찾을 수 없습니다: " + configPath);
        }

        if (!FirebaseApp.getApps().isEmpty()) {
            return FirebaseApp.getApps().getFirst();
        }

        try (InputStream inputStream = Files.newInputStream(path)) {
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.fromStream(inputStream))
                    .build();

            return FirebaseApp.initializeApp(options);
        }
    }

    @Bean
    public FirebaseMessaging firebaseMessaging(FirebaseApp firebaseApp) {
        return FirebaseMessaging.getInstance(firebaseApp);
    }
}
