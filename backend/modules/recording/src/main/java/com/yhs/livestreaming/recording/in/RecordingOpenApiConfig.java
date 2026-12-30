package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.in.dto.RecordingStatusResponse;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import java.util.ArrayList;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 다시보기 API의 명세 보정. {@code @SecurityRequirement}를 여러 개 적으면 "쿠키 또는 CSRF"로 나가므로 삭제의 요구사항을 실제 동작대로 하나로
 * 합친다(broadcast의 같은 보정과 같은 방식). 소유자 상태의 이유 두 필드에는 JSON null을 허용한다. springdoc은 {@code nullable}을 type에만
 * 반영하고 enum에는 넣지 않는데, 둘은 따로 검사되어 null인 정상 응답이 명세에 어긋난다.
 */
@Configuration(proxyBeanMethods = false)
class RecordingOpenApiConfig {

    private static final List<String> NULLABLE_ENUMS = List.of("stopReason", "holdReason");

    @Bean
    OpenApiCustomizer recordingNullableEnumCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            Schema<?> status = openApi.getComponents().getSchemas().get(RecordingStatusResponse.class.getSimpleName());
            if (status != null) {
                NULLABLE_ENUMS.forEach(name -> allowNull(status.getProperties().get(name)));
            }
        };
    }

    @Bean
    OperationCustomizer recordingSecurityRequirementCustomizer() {
        return (operation, handlerMethod) -> {
            List<SecurityRequirement> requirements = operation.getSecurity();
            if (handlerMethod.getBeanType() == ApiV1RecordingController.class && requirements != null
                    && requirements.size() > 1) {
                SecurityRequirement all = new SecurityRequirement();
                requirements.forEach(requirement -> requirement.forEach(all::addList));
                operation.setSecurity(List.of(all));
            }
            return operation;
        };
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void allowNull(Schema property) {
        List values = new ArrayList(property.getEnum());
        if (!values.contains(null)) {
            values.add(null);
            property.setEnum(values);
        }
    }
}
