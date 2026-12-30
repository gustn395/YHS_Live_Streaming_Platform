package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.in.dto.RecordingStatusResponse;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 소유자 상태의 이유 두 필드에 JSON null을 허용한다. springdoc은 {@code nullable}을 type에만 반영하고 enum에는 넣지 않는데, 둘은 따로 검사되어
 * null인 정상 응답이 명세에 어긋난다.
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

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void allowNull(Schema property) {
        List values = new ArrayList(property.getEnum());
        if (!values.contains(null)) {
            values.add(null);
            property.setEnum(values);
        }
    }
}
