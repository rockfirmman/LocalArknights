package org.springframework.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public abstract class DigestUtils {

    public static String md5DigestAsHex(byte[] bytes) {
        MessageDigest md = getMd5();
        byte[] digest = md.digest(bytes);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static String md5DigestAsHex(String value) {
        return md5DigestAsHex(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static MessageDigest getMd5() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
