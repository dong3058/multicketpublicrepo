# Step 1: 애플리케이션 빌드
# --platform=$BUILDPLATFORM — Java 컴파일 결과(class/jar)는 아키텍처를 안 타므로, 타겟이 arm64여도
# 이 단계는 항상 빌드 러너의 네이티브 아키텍처(GitHub Actions는 amd64)로 돌린다. 지정을 안 하면
# buildx가 최종 타겟 아키텍처에 맞춰 이 단계까지 QEMU로 에뮬레이션해서, 몇 분짜리 Gradle 빌드 전체가
# 느려진다 — 에뮬레이션은 가벼운 2단계(jar 복사뿐)에만 걸리게 둔다.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS builder

# 작업 디렉토리 설정
WORKDIR /app

# Gradle Wrapper와 관련 파일 복사
COPY gradlew .
COPY gradle gradle
COPY build.gradle .
COPY settings.gradle .
RUN chmod +x ./gradlew

# 모듈 소스 복사 — 멀티 모듈(common/domain/infra/app). 실행 jar는 app 모듈에서만 만든다.
COPY common common
COPY domain domain
COPY infra infra
COPY app app

RUN ./gradlew clean :app:bootJar --no-daemon -x test

# Step 2: 런타임 이미지 생성
FROM eclipse-temurin:21-jdk

# 실행 디렉토리 설정
WORKDIR /mulTicket

# 빌드 단계에서 생성된 JAR 파일 복사
COPY --from=builder /app/app/build/libs/*-SNAPSHOT.jar app.jar

# 애플리케이션이 사용할 포트 노출
EXPOSE 8080

# 애플리케이션 실행 명령
# -Xmx768m: 4GB 메모리 서버(Redis Stack 1GB + RabbitMQ 512MB + OS/기타 1GB 예약)에서
# 앱 컨테이너에 남는 예산(~1.4GB) 안에 메타스페이스·스레드 스택 등 네이티브 오버헤드까지
# 포함해 안전하게 들어오도록 최대 힙을 명시적으로 고정한다.
# -XX:-UseBASE64Intrinsics: Java4Shell 비상 조치 — JIT의 Base64 인트린직을 꺼서 해당 취약 경로를 막는다.
ENTRYPOINT ["java", "-XX:-UseBASE64Intrinsics", "-Duser.timezone=Asia/Seoul", "-Xmx768m", "-jar", "app.jar"]
