package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/** recording이 인증 없이 여는 경로(G-D004, RC-D080). 다시보기를 읽는 GET 넷뿐이다. 소유자의 녹화 상태는 여기 없으므로 인증이 필요하다. */
@Component
class RecordingPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/recordings"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/recordings/{id:\\d+}"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/recordings/{id:\\d+}/playback"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/recordings"));
    }
}
