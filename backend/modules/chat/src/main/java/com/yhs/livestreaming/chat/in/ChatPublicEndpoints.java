package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * chat이 인증 없이 여는 경로(G-D004). 기록 조회와 접속자 수(CH-D047)는 GET이면서 방송 ID가 숫자일 때만 공개다(원문 C-05, CH-D011). 같은 경로의 다른
 * 메서드와 하위 경로(메시지 삭제 등)는 공개 패턴에 걸리지 않고 인증이 필요하다. WebSocket 핸드셰이크 {@code GET /ws/chat}은 비로그인
 * 읽기 연결을 위해 공개다(CH-D015 (1)). 하위 경로({@code /ws/*})는 열지 않는다. 연결 뒤의 인가는 STOMP 프레임마다 한다(CH-D017).
 */
@Component
class ChatPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/chats"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/chats/connections"),
                PublicEndpoint.of(HttpMethod.GET, "/ws/chat"));
    }
}
