package com.enterprise.policyqa.ingestion;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class HashingUtils {

    private HashingUtils() {}

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    public static String sha256Hex(String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String normalizeQuery(String raw) {
        if (raw == null) {
            return "";
        }
        String collapsed = raw.trim().toLowerCase().replaceAll("\\s+", " ");
        return collapsed.replaceAll("[?!.,;:]+$", "");
    }
}
