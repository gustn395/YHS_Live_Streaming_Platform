package com.yhs.livestreaming.recording.domain;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 조각으로 나눠 올리는 파일의 해시(RC-D052). 조각을 순서대로 넣으면 전체 SHA-256과, Storage가 완성된 객체에 붙이는 ETag를 계산한다. ETag는
 * 조각마다의 MD5를 이어 붙여 다시 MD5를 낸 값과 조각 수다.
 */
public class MultipartDigest {

    /** 마지막을 뺀 모든 조각의 크기. 같은 파일이라도 이 값이 다르면 ETag가 달라진다. */
    public static final int PART_SIZE = 16 * 1024 * 1024;

    private final MessageDigest whole = digest("SHA-256");
    private final ByteArrayOutputStream parts = new ByteArrayOutputStream();
    private long size;
    private int count;

    /** @return 이 조각의 MD5 */
    public byte[] add(byte[] buffer, int length) {
        whole.update(buffer, 0, length);
        MessageDigest part = digest("MD5");
        part.update(buffer, 0, length);
        byte[] md5 = part.digest();
        parts.writeBytes(md5);
        size += length;
        count++;
        return md5;
    }

    public long size() {
        return size;
    }

    /** 끝까지 넣은 뒤 한 번만 부른다. */
    public String sha256() {
        return HexFormat.of().formatHex(whole.digest());
    }

    public String etag() {
        return HexFormat.of().formatHex(digest("MD5").digest(parts.toByteArray())) + "-" + count;
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex); // 모든 Java가 제공한다
        }
    }
}
