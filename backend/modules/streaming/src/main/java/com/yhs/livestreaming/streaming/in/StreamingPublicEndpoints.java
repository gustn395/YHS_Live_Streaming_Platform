package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/** streaming이 인증 없이 여는 경로(G-D004). 재생 정보(ST-D031)·송출 상태(ST-D032)·시청자 수(ST-D047)의 GET만, 숫자 ID일 때만 공개다. */
@Component
class StreamingPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/stream"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/stream/status"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/viewers"));
    }
}
