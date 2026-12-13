package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.member.app.limit.ClientAddress;
import com.yhs.livestreaming.member.app.limit.IpRange;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 신뢰 프록시 대역(MB-D051). {@code member.client-ip.trusted-proxies}(환경변수 {@code MEMBER_CLIENTIP_TRUSTEDPROXIES},
 * 쉼표 구분)에 IP 리터럴·CIDR만 둔다. 기본값은 빈 목록이며 이때는 어떤 직전 홉도 신뢰하지 않는다(X-Forwarded-For 무시).
 * 형식·접두사가 틀렸거나 {@code /0}·IPv4-mapped 전체 대역이면 기동에 실패하고, 적용한 목록은 기동 때 INFO로 남긴다.
 */
@ConfigurationProperties("member.client-ip")
public class MemberClientIpProperties {

    private static final Logger log = LoggerFactory.getLogger(MemberClientIpProperties.class);

    private final List<String> trustedProxies;
    private final List<IpRange> ranges;

    public MemberClientIpProperties(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
        this.ranges = this.trustedProxies.stream().map(IpRange::parse).toList();
        log.info("클라이언트 IP 신뢰 프록시 대역(MB-D051): {}", ranges.isEmpty() ? "없음(X-Forwarded-For 무시)" : ranges);
    }

    public List<String> trustedProxies() {
        return trustedProxies;
    }

    /** 정규화한 전체 주소로 판정한다(MB-D050 ⑤). */
    boolean isTrusted(ClientAddress address) {
        for (IpRange range : ranges) {
            if (range.contains(address)) {
                return true;
            }
        }
        return false;
    }
}
