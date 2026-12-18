package com.example.wrongbook.util;

import com.example.wrongbook.common.BizException;
import org.springframework.util.StringUtils;

import java.util.Base64;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 题图附件和识别请求共用大小、编码和文件头校验。识别接口不接收 GIF 或裸 Base64。 */
public record QuestionImage(String extension, byte[] bytes) {
    private static final Pattern HEADER =
            Pattern.compile("^data:image/(jpeg|png|webp|gif);base64,", Pattern.CASE_INSENSITIVE);
    private static final int ATTACHMENT_BYTES = 10 * 1024 * 1024;

    public static QuestionImage attachment(String value) {
        return decode(value, ATTACHMENT_BYTES, false);
    }

    public static void validateForRecognition(String value, int maxBytes) {
        decode(value, maxBytes, true);
    }

    private static QuestionImage decode(String value, int maxBytes, boolean recognition) {
        if (!StringUtils.hasText(value)) throw new BizException("请选择题目图片");
        if (maxBytes <= 0) throw new IllegalStateException("图片大小上限必须大于 0");
        Matcher header = HEADER.matcher(value);
        String format = null;
        String data = value;
        if (header.find()) {
            format = header.group(1).toLowerCase(Locale.ROOT);
            data = value.substring(header.end());
        }
        if (recognition && (format == null || "gif".equals(format))) {
            throw new BizException("图片识别仅支持 JPG、PNG 或 WebP 的合法 Base64 数据");
        }
        String limit = "图片不能超过 " + maxBytes / 1024 / 1024 + "MB";
        if (data.length() > ((maxBytes + 2L) / 3) * 4) throw new BizException(limit);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            throw new BizException("请使用合法 Base64 图片数据");
        }
        if (bytes.length > maxBytes) throw new BizException(limit);
        String actual = detect(bytes);
        if (actual == null || (format != null && !actual.equals(format))) {
            throw new BizException("图片内容无效或与声明格式不一致");
        }
        return new QuestionImage(actual.equals("jpeg") ? ".jpg" : "." + actual, bytes);
    }

    private static String detect(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 255) == 0xFF && (bytes[1] & 255) == 0xD8
                && (bytes[2] & 255) == 0xFF) return "jpeg";
        if (bytes.length >= 8 && (bytes[0] & 255) == 0x89 && matches(bytes, 1, "PNG\r\n\032\n")) return "png";
        if (matches(bytes, 0, "RIFF") && matches(bytes, 8, "WEBP")) return "webp";
        if (matches(bytes, 0, "GIF87a") || matches(bytes, 0, "GIF89a")) return "gif";
        return null;
    }

    private static boolean matches(byte[] bytes, int offset, String expected) {
        if (bytes.length < offset + expected.length()) return false;
        for (int i = 0; i < expected.length(); i++) {
            if (bytes[offset + i] != (byte) expected.charAt(i)) return false;
        }
        return true;
    }
}
