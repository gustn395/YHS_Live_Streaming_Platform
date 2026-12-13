package com.yhs.livestreaming.member.app.limit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * IP 문자열 리터럴 파서(MB-D050 ③⑤). DNS를 조회하지 않고, 모호한 표기는 받지 않는다.
 * <ul>
 *     <li>IPv4는 점 네 개로 나눈 10진수만(축약·앞자리 0·8진·16진·정수 표기 거부). IPv6 표기 안의 IPv4도 같다.</li>
 *     <li>IPv6는 16진 그룹과 {@code ::} 하나만. zone id·괄호·포트·공백은 거부한다.</li>
 * </ul>
 * 결과는 표기 그대로의 바이트(IPv4 4바이트, IPv6 16바이트)다. IPv4-mapped 변환은 호출자가 한다.
 */
final class IpLiterals {

    private static final String OCTET = "(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "\\." + OCTET + "\\." + OCTET + "\\." + OCTET);
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9A-Fa-f:.]+");
    private static final Pattern HEX_GROUP = Pattern.compile("[0-9A-Fa-f]{1,4}");

    private IpLiterals() {
    }

    /** 표기가 올바르면 바이트, 아니면 {@code null}. */
    static byte[] parse(String literal) {
        if (literal == null || literal.isEmpty()) {
            return null;
        }
        return literal.indexOf(':') >= 0 ? parseIpv6(literal) : parseIpv4(literal);
    }

    /** IPv4-mapped IPv6({@code ::ffff:a.b.c.d}) 주소의 마지막 4바이트(IPv4). 호출 전에 {@link #isIpv4Mapped}로 확인한다. */
    static byte[] ipv4OfMapped(byte[] mapped) {
        return Arrays.copyOfRange(mapped, 12, 16);
    }

    static boolean isIpv4Mapped(byte[] address) {
        if (address.length != 16) {
            return false;
        }
        for (int i = 0; i < 10; i++) {
            if (address[i] != 0) {
                return false;
            }
        }
        return address[10] == (byte) 0xff && address[11] == (byte) 0xff;
    }

    /** RFC 5952 표기: 소문자, 그룹 앞 0 제거, 가장 긴(같으면 앞쪽) 2개 이상 연속 0 그룹만 {@code ::}로 줄인다. */
    static String format(byte[] address) {
        if (address.length == 4) {
            return (address[0] & 0xff) + "." + (address[1] & 0xff) + "." + (address[2] & 0xff) + "." + (address[3] & 0xff);
        }
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = ((address[2 * i] & 0xff) << 8) | (address[2 * i + 1] & 0xff);
        }
        int bestStart = -1;
        int bestLength = 0;
        for (int i = 0; i < 8; ) {
            if (groups[i] != 0) {
                i++;
                continue;
            }
            int start = i;
            while (i < 8 && groups[i] == 0) {
                i++;
            }
            if (i - start > bestLength) {
                bestStart = start;
                bestLength = i - start;
            }
        }
        if (bestLength < 2) {
            bestStart = -1;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                out.append("::");
                i += bestLength - 1;
                continue;
            }
            if (out.length() > 0 && out.charAt(out.length() - 1) != ':') {
                out.append(':');
            }
            out.append(Integer.toHexString(groups[i]));
        }
        return out.toString();
    }

    private static byte[] parseIpv4(String literal) {
        if (!IPV4.matcher(literal).matches()) {
            return null;
        }
        String[] parts = literal.split("\\.");
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            bytes[i] = (byte) Integer.parseInt(parts[i]);
        }
        return bytes;
    }

    private static byte[] parseIpv6(String literal) {
        if (!IPV6_CHARS.matcher(literal).matches()) {
            return null;
        }
        int compressed = literal.indexOf("::");
        if (compressed >= 0 && literal.indexOf("::", compressed + 1) >= 0) {
            return null;
        }
        List<Integer> head;
        List<Integer> tail;
        if (compressed < 0) {
            head = groups(literal, true);
            tail = List.of();
            if (head == null || head.size() != 8) {
                return null;
            }
        } else {
            head = groups(literal.substring(0, compressed), false);
            tail = groups(literal.substring(compressed + 2), true);
            if (head == null || tail == null || head.size() + tail.size() > 7) {
                return null;
            }
        }
        byte[] bytes = new byte[16];
        for (int i = 0; i < head.size(); i++) {
            put(bytes, i, head.get(i));
        }
        for (int i = 0; i < tail.size(); i++) {
            put(bytes, 8 - tail.size() + i, tail.get(i));
        }
        return bytes;
    }

    /** 콜론으로 나눈 16비트 그룹 목록. 마지막 칸에만 IPv4 표기(그룹 2개)를 허용한다. 틀리면 {@code null}. */
    private static List<Integer> groups(String part, boolean ipv4AllowedLast) {
        List<Integer> groups = new ArrayList<>();
        if (part.isEmpty()) {
            return groups;
        }
        String[] items = part.split(":", -1);
        for (int i = 0; i < items.length; i++) {
            String item = items[i];
            if (item.indexOf('.') >= 0) {
                if (!ipv4AllowedLast || i != items.length - 1) {
                    return null;
                }
                byte[] ipv4 = parseIpv4(item);
                if (ipv4 == null) {
                    return null;
                }
                groups.add(((ipv4[0] & 0xff) << 8) | (ipv4[1] & 0xff));
                groups.add(((ipv4[2] & 0xff) << 8) | (ipv4[3] & 0xff));
            } else if (HEX_GROUP.matcher(item).matches()) {
                groups.add(Integer.parseInt(item, 16));
            } else {
                return null;
            }
        }
        return groups;
    }

    private static void put(byte[] bytes, int group, int value) {
        bytes[2 * group] = (byte) (value >>> 8);
        bytes[2 * group + 1] = (byte) value;
    }
}
