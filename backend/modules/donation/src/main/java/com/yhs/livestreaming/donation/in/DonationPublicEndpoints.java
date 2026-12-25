package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.global.security.PublicEndpoint;
import com.yhs.livestreaming.global.security.PublicEndpointContributor;
import java.util.Collection;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * donation이 인증 없이 여는 경로(G-D004, DN-D015). 후원 목록과 합계는 GET이면서 방송 ID가 숫자일 때만 공개다. 다른 메서드·하위 경로와 후원
 * 주문 API는 인증이 필요하다.
 */
@Component
class DonationPublicEndpoints implements PublicEndpointContributor {

    @Override
    public Collection<PublicEndpoint> publicEndpoints() {
        return List.of(PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/donations"),
                PublicEndpoint.of(HttpMethod.GET, "/api/v1/broadcasts/{id:\\d+}/donations/summary"));
    }
}
