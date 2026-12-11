package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * T3 S1：病历规范化哈希。
 *
 * <p>把病历关键字段按稳定键序规范化为 JSON，再计算 SHA-256(hex)。
 * 同一内容得到同一哈希；任一字段变化哈希变化。
 */
public final class MedicalRecordCanonicalizer {

    private MedicalRecordCanonicalizer() {
    }

    public static String sha256Hex(Object value) {
        String canonical = canonicalJson(value);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String canonicalJson(Object value) {
        Object normalized = normalize(value);
        return JSON.toJSONString(normalized,
                JSONWriter.Feature.MapSortField,
                JSONWriter.Feature.WriteMapNullValue);
    }

    @SuppressWarnings("unchecked")
    private static Object normalize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map) {
            TreeMap<String, Object> sorted = new TreeMap<String, Object>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                sorted.put(String.valueOf(e.getKey()), normalize(e.getValue()));
            }
            return sorted;
        }
        if (value instanceof Iterable) {
            List<Object> list = new ArrayList<Object>();
            for (Object item : (Iterable<?>) value) {
                list.add(normalize(item));
            }
            return list;
        }
        if (value.getClass().isArray()) {
            Object[] arr = (Object[]) value;
            List<Object> list = new ArrayList<Object>();
            for (Object item : arr) {
                list.add(normalize(item));
            }
            return list;
        }
        return value;
    }
}
