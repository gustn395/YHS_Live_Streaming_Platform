package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.member.app.api.ClientIpApi;
import com.yhs.livestreaming.member.app.limit.ClientAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 요청 제한에 쓰는 클라이언트 IP 판정(MB-D050). 전역 forward-headers·Tomcat RemoteIpValve는 쓰지 않고 member 인증 경로와, 공개 계약
 * {@link ClientIpApi}를 쓰는 채팅 연결 제한(MB-D053)만 이 판정기를 쓴다(⑧).
 * <ol>
 *     <li>직전 홉({@code getRemoteAddr()})이 신뢰 대역이 아니면 그 주소다. {@code Forwarded}는 읽지 않는다.</li>
 *     <li>신뢰 대역이면 {@code X-Forwarded-For} 줄을 도착 순서대로 이어 오른쪽부터 읽고, 신뢰 주소는 건너뛰어 처음 만난 비신뢰 주소를 쓴다.</li>
 *     <li>헤더 없음·잘못된 값·모두 신뢰·오른쪽 10개를 넘는 검사는 직전 홉으로 대체한다. 10번째에서 비신뢰 주소를 찾으면 정상 판정이다.</li>
 *     <li>비신뢰 주소를 찾거나 대체 조건에 닿으면 끝낸다: 그보다 왼쪽 값은 읽지 않는다(④).</li>
 * </ol>
 * 비정상 헤더 WARN은 사유만 남기고(값 미기록) 사유별 60초에 한 번으로 억제한다(⑦).
 */
class ClientIpResolver implements ClientIpApi {

    static final String FORWARDED_FOR = "X-Forwarded-For";
    static final int MAX_ENTRIES = 10;
    static final Duration WARN_INTERVAL = Duration.ofSeconds(60);

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);

    enum Reason { INVALID_VALUE, HOP_LIMIT }

    private final MemberClientIpProperties properties;
    private final Clock clock;
    private final Map<Reason, WarnWindow> warnWindows = new EnumMap<>(Reason.class);

    ClientIpResolver(MemberClientIpProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public String rateLimitSubject(String remoteAddress, List<String> forwardedForValues) {
        return resolve(remoteAddress, forwardedForValues).rateLimitSubject();
    }

    ClientAddress resolve(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders(FORWARDED_FOR);
        return resolve(request.getRemoteAddr(), headers == null ? List.of() : Collections.list(headers));
    }

    private ClientAddress resolve(String remoteAddress, List<String> lines) {
        ClientAddress peer = ClientAddress.ofRemote(remoteAddress);
        if (!properties.isTrusted(peer) || lines.isEmpty()) {
            return peer;
        }
        int examined = 0;
        for (int line = lines.size() - 1; line >= 0; line--) {
            String value = lines.get(line);
            int end = value.length();
            while (true) {
                int comma = end == 0 ? -1 : value.lastIndexOf(',', end - 1);
                Optional<ClientAddress> item = ClientAddress.parse(value.substring(comma + 1, end).strip());
                examined++;
                if (item.isEmpty()) {
                    warn(Reason.INVALID_VALUE);
                    return peer;
                }
                if (!properties.isTrusted(item.get())) {
                    return item.get();
                }
                boolean moreLeft = comma >= 0 || line > 0;
                if (examined == MAX_ENTRIES) {
                    if (moreLeft) {
                        warn(Reason.HOP_LIMIT);
                    }
                    return peer;
                }
                if (comma < 0) {
                    break;
                }
                end = comma;
            }
        }
        return peer; // 모두 신뢰 주소
    }

    private void warn(Reason reason) {
        long suppressed;
        Instant now = clock.instant();
        synchronized (warnWindows) {
            WarnWindow window = warnWindows.get(reason);
            if (window != null && now.isBefore(window.until)) {
                window.suppressed++;
                return;
            }
            suppressed = window == null ? 0 : window.suppressed;
            warnWindows.put(reason, new WarnWindow(now.plus(WARN_INTERVAL)));
        }
        log.warn("신뢰 프록시가 보낸 X-Forwarded-For를 쓰지 않고 직전 홉으로 판정했다(사유={}, 직전 창 억제 {}건)",
                reason, suppressed);
    }

    private static final class WarnWindow {
        private final Instant until;
        private long suppressed;

        private WarnWindow(Instant until) {
            this.until = until;
        }
    }
}
