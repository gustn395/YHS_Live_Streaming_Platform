package com.yhs.livestreaming.streaming.in;

import io.swagger.v3.oas.models.security.SecurityRequirement;
import java.util.List;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 송출 제어 API의 OpenAPI 보안 요구사항 보정(G-D008). {@code @SecurityRequirement}를 여러 개 적으면 "쿠키 또는 CSRF"로 나가므로,
 * {@link ApiV1StreamingController}의 요구사항을 원소 하나("쿠키 그리고 CSRF")로 합친다(broadcast·member의 같은 보정과 같은 방식).
 */
@Configuration(proxyBeanMethods = false)
class StreamingOpenApiConfig {

    @Bean
    OperationCustomizer streamingSecurityRequirementCustomizer() {
        return (operation, handlerMethod) -> {
            List<SecurityRequirement> requirements = operation.getSecurity();
            if (handlerMethod.getBeanType() != ApiV1StreamingController.class || requirements == null
                    || requirements.size() < 2) {
                return operation;
            }
            SecurityRequirement all = new SecurityRequirement();
            requirements.forEach(requirement -> requirement.forEach(all::addList));
            operation.setSecurity(List.of(all));
            return operation;
        };
    }
}
