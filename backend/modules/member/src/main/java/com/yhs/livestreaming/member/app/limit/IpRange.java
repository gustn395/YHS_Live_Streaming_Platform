package com.yhs.livestreaming.member.app.limit;

import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * 신뢰 프록시 대역 한 항목(MB-D051). 리터럴 또는 CIDR만 받고, 판정은 정규화한 주소 바이트로 한다.
 * <ul>
 *     <li>IPv4-mapped 표기({@code ::ffff:a.b.c.d/n}, n ≥ 96)는 IPv4 {@code a.b.c.d/(n-96)}로 바꾼 뒤 검사한다.</li>
 *     <li>모든 주소를 신뢰하는 {@code /0}과, {@code ::ffff:0:0/96}(IPv4 전체)을 포함하는 IPv6 대역은 거부한다.</li>
 * </ul>
 */
public final class IpRange {

    private static final Pattern PREFIX = Pattern.compile("[0-9]{1,3}");
    private static final byte[] MAPPED_PREFIX = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff};

    private final byte[] network;
    private final int prefix;

    private IpRange(byte[] network, int prefix) {
        this.network = network;
        this.prefix = prefix;
    }

    /** @throws IllegalArgumentException 형식·접두사가 틀렸거나 지나치게 넓은 대역 */
    public static IpRange parse(String entry) {
        String text = entry == null ? "" : entry.strip();
        int slash = text.indexOf('/');
        String address = slash < 0 ? text : text.substring(0, slash);
        byte[] raw = IpLiterals.parse(address);
        if (raw == null) {
            throw new IllegalArgumentException("신뢰 프록시 대역은 IP 리터럴 또는 CIDR만 쓴다(호스트 이름·모호한 표기 금지): " + text);
        }
        int bits = raw.length * 8;
        int prefix = bits;
        if (slash >= 0) {
            String number = text.substring(slash + 1);
            if (!PREFIX.matcher(number).matches() || Integer.parseInt(number) > bits) {
                throw new IllegalArgumentException("신뢰 프록시 대역의 접두사 길이가 틀렸다: " + text);
            }
            prefix = Integer.parseInt(number);
        }
        if (raw.length == 16 && IpLiterals.isIpv4Mapped(raw) && prefix >= 96) {
            raw = IpLiterals.ipv4OfMapped(raw);
            prefix -= 96;
        } else if (raw.length == 16 && prefix <= 96 && samePrefix(raw, pad(MAPPED_PREFIX), prefix)) {
            throw new IllegalArgumentException("IPv4-mapped 대역(::ffff:0:0/96) 전체를 포함하는 대역은 쓸 수 없다: " + text);
        }
        if (prefix == 0) {
            throw new IllegalArgumentException("모든 주소를 신뢰하는 대역(/0)은 쓸 수 없다: " + text);
        }
        return new IpRange(mask(raw, prefix), prefix);
    }

    public boolean contains(ClientAddress address) {
        byte[] bytes = address.bytes();
        return bytes != null && bytes.length == network.length && samePrefix(bytes, network, prefix);
    }

    private static boolean samePrefix(byte[] a, byte[] b, int prefix) {
        int full = prefix / 8;
        for (int i = 0; i < full; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        int rest = prefix % 8;
        if (rest == 0) {
            return true;
        }
        int bitMask = (0xff << (8 - rest)) & 0xff;
        return (a[full] & bitMask) == (b[full] & bitMask);
    }

    private static byte[] mask(byte[] raw, int prefix) {
        byte[] masked = raw.clone();
        for (int bit = prefix; bit < masked.length * 8; bit++) {
            masked[bit / 8] &= (byte) ~(0x80 >>> (bit % 8));
        }
        return masked;
    }

    private static byte[] pad(byte[] prefixBytes) {
        return Arrays.copyOf(prefixBytes, 16);
    }

    @Override
    public String toString() {
        return IpLiterals.format(network) + "/" + prefix;
    }
}
