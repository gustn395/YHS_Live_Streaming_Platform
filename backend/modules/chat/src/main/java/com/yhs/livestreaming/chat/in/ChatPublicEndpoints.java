package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * chat이 인증 없이 여는 경로(G-D004). 기록 조회는 GET이면서 방송 ID가 숫자일 때만 공개다(원문 C-05, CH-D011). 같은 경로의 다른
 * 메서드와 하위 경로(메시지 삭제 등)는 공개 패턴에 걸리지 않고 인증이 필요하다.
 */
@Component
class ChatPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/chats"));
    }
}
