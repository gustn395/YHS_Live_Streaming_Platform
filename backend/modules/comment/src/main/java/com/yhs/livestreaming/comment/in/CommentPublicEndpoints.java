package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * comment가 인증 없이 여는 경로(G-D004). 목록은 GET이면서 방송 ID가 숫자일 때만 공개다(CM-D003). 같은 경로의 POST(작성)와 하위 경로는
 * 공개 패턴에 걸리지 않고 인증이 필요하다.
 */
@Component
class CommentPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/comments"));
    }
}
