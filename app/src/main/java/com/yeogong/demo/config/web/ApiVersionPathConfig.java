package com.yeogong.demo.config.web;

import com.yeogong.demo.admin.AdminV2Controller;
import com.yeogong.demo.creator.controller.CreatorV2Controller;
import com.yeogong.demo.payment.controller.WebhookController;
import com.yeogong.demo.performance.controller.PerformanceV2Controller;
import com.yeogong.demo.s3file.controller.R2WebhookController;
import com.yeogong.demo.s3file.controller.S3V2Controller;
import com.yeogong.demo.share.controller.ShareController;
import com.yeogong.demo.ticket.controller.TicketV3Controller;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

/**
 * 모든 REST 컨트롤러 경로 앞에 {@code /api/v1}을 일괄로 붙인다 — 지금의 dev 브랜치 경로 전체를
 * 1.0.0 기준선으로 고정하고, 다음 breaking change부터는 새 버전 prefix로 분리할 수 있게 하기 위한
 * 하드 컷오버다(기존 경로는 더 이상 유효하지 않다).
 *
 * <p>대상은 우리 패키지({@code com.yeogong.demo}) 안의 컨트롤러로만 좁힌다 — springdoc-openapi의
 * 문서 생성용 내부 클래스({@code OpenApiWebMvcResource}, {@code SwaggerConfigResource} 등)도
 * {@code @RestController}라서, 어노테이션만으로 걸면 {@code /v3/api-docs}/
 * {@code /v3/api-docs/swagger-config}까지 같이 밀려 Swagger UI가 "Failed to load remote
 * configuration"으로 깨진다.</p>
 *
 * <p>{@link WebhookController}(PortOne)/{@link R2WebhookController}(Cloudflare R2)는 제외한다 —
 * 외부 벤더가 미리 등록해둔 콜백 URL이라, 경로가 바뀌면 벤더 쪽 설정을 코드 밖에서 따로 갱신하지
 * 않는 한 조용히 끊긴다.</p>
 *
 * <p>{@link ShareController}(공연 공유 카드, GET /p/{id})도 제외한다 — 메신저로 공유되는 짧은 URL이라
 * /api/v1이 붙으면 이미 공유된 링크가 전부 끊긴다.</p>
 *
 * <p>v2·v3 전용 컨트롤러({@code *V2Controller}·{@code *V3Controller}, api-versioning 스킬 참고)도 제외한다 — 이미
 * {@code @RequestMapping("/api/v2/...")}처럼 전체 경로를 직접 명시하므로, 여기서 또
 * {@code /api/v1}을 붙이면 {@code /api/v1/api/v2/...}가 된다.</p>
 */
@Configuration
public class ApiVersionPathConfig implements WebMvcConfigurer {

    private static final String API_V1_PREFIX = "/api/v1";
    private static final String OUR_BASE_PACKAGE = "com.yeogong.demo";

    // v2 전용 컨트롤러 — 경로를 직접 명시하므로 전역 /api/v1 prefix 대상에서 뺀다.
    private static final Set<Class<?>> V2_CONTROLLERS = Set.of(
            PerformanceV2Controller.class, CreatorV2Controller.class, AdminV2Controller.class,
            S3V2Controller.class);

    // v3 전용 컨트롤러 — v2와 같은 이유로 뺀다.
    private static final Set<Class<?>> V3_CONTROLLERS = Set.of(TicketV3Controller.class);

    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        configurer.addPathPrefix(API_V1_PREFIX,
                HandlerTypePredicate.forBasePackage(OUR_BASE_PACKAGE)
                        .and(HandlerTypePredicate.forAnnotation(RestController.class))
                        .and(controllerType -> controllerType != WebhookController.class
                                && controllerType != R2WebhookController.class
                                && controllerType != ShareController.class
                                && !V2_CONTROLLERS.contains(controllerType)
                                && !V3_CONTROLLERS.contains(controllerType)));
    }
}
