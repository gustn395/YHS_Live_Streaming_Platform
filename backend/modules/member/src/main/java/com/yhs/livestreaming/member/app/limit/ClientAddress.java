package com.yhs.livestreaming.member.app.limit;

import java.util.Arrays;
import java.util.Optional;

/**
 * 판정이 끝난 클라이언트 IP(MB-D050, MB-D052). 값은 정규화한 전체 주소다: IPv4-mapped IPv6는 IPv4로, IPv6는 소문자 축약
 * 표기로 바꾼다. 신뢰 프록시 판정은 전체 주소로 하고, 요청 제한 키만 {@link #rateLimitSubject()}(IPv4는 주소, IPv6는 /64)를 쓴다.
 */
public final class ClientAddress {

    private final String value;
    private final byte[] bytes; // null: 소켓이 준 값을 해석하지 못함(어떤 대역에도 속하지 않는다)

    private ClientAddress(String value, byte[] bytes) {
        this.value = value;
        this.bytes = bytes;
    }

    /** 헤더 등 외부 문자열. 엄격한 리터럴만 받는다(DNS 조회 없음). */
    public static Optional<ClientAddress> parse(String literal) {
        byte[] raw = IpLiterals.parse(literal);
        return raw == null ? Optional.empty() : Optional.of(of(raw));
    }

    /** 직전 홉({@code getRemoteAddr()}). 소켓 주소의 zone id만 떼고 해석한다. */
    public static ClientAddress ofRemote(String remoteAddr) {
        String literal = remoteAddr == null ? "" : remoteAddr;
        int zone = literal.indexOf('%');
        if (zone >= 0 && literal.indexOf(':') >= 0) {
            literal = literal.substring(0, zone);
        }
        return parse(literal).orElseGet(() -> new ClientAddress(remoteAddr == null ? "" : remoteAddr, null));
    }

    static ClientAddress of(byte[] raw) {
        byte[] normalized = IpLiterals.isIpv4Mapped(raw) ? IpLiterals.ipv4OfMapped(raw) : raw.clone();
        return new ClientAddress(IpLiterals.format(normalized), normalized);
    }

    public String value() {
        return value;
    }

    /** 요청 제한 키의 원료(MB-D052 ②): IPv4는 주소 그대로, IPv6는 앞 64비트 네트워크({@code <prefix>::/64}). */
    public String rateLimitSubject() {
        if (bytes == null || bytes.length == 4) {
            return value;
        }
        byte[] network = Arrays.copyOf(bytes, 16);
        Arrays.fill(network, 8, 16, (byte) 0);
        return IpLiterals.format(network) + "/64";
    }

    /** 대역 판정용 바이트(정규화 뒤). 해석하지 못한 값이면 {@code null}. */
    byte[] bytes() {
        return bytes;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClientAddress that && value.equals(that.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value;
    }
}
