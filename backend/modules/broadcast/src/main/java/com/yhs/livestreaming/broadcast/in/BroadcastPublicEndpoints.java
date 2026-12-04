package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * broadcast가 인증 없이 여는 경로(G-D004). 방송 상세는 GET이면서 숫자 ID일 때만 공개다(BC-D026). 그래서 {@code /me} 같은 다른
 * 하위 경로는 공개 패턴에 걸리지 않고 인증이 필요하다. 공개 목록은 정확히 {@code GET /api/v1/broadcasts}만 공개다(BC-D031).
 */
@Component
class BroadcastPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}"),
                // 공개 목록(BC-D031). 같은 경로의 POST(생성)는 공개가 아니다
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts"));
    }
}
