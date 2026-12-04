package com.cyxy.utils;

import com.cyxy.exception.CYXYException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 邮箱授权码 AES-256-GCM 加解密工具。
 * 密钥来自 application-local.yml 的 cyxy.mail.encrypt-key（绝不硬编码入库）。
 * 每次加密使用 12 字节随机 IV 拼在密文头部，Base64 编码落库。
 */
@Component
public class MailCryptoUtil {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BIT_LENGTH = 128;

    private final SecureRandom secureRandom = new SecureRandom();
    private final String configuredKey;

    public MailCryptoUtil(@Value("${cyxy.mail.encrypt-key:}") String configuredKey) {
        this.configuredKey = configuredKey == null ? "" : configuredKey.trim();
    }

    public String encrypt(String plainText) {
        return encryptWithKey(plainText, resolveSecretKey());
    }

    public String decrypt(String cipherBase64) {
        return decryptWithKey(cipherBase64, resolveSecretKey());
    }

    public boolean isKeyConfigured() {
        return !configuredKey.isBlank();
    }

    /** 允许单测直接传入密钥验证加解密，不依赖 Spring 容器 */
    public String encryptWithKey(String plainText, SecretKeySpec keySpec) {
        if (plainText == null || plainText.isBlank()) {
            throw new CYXYException(400, "授权码不能为空");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BIT_LENGTH, iv));
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[IV_LENGTH + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, IV_LENGTH);
            System.arraycopy(encrypted, 0, combined, IV_LENGTH, encrypted.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new CYXYException(500, "授权码加密失败：" + e.getMessage());
        }
    }

    public String decryptWithKey(String cipherBase64, SecretKeySpec keySpec) {
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            throw new CYXYException(500, "邮箱授权码密文为空，请在「邮箱配置」重新保存");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(cipherBase64);
            if (combined.length <= IV_LENGTH) {
                throw new CYXYException(500, "邮箱授权码密文格式无效");
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_LENGTH);
            byte[] cipherBytes = Arrays.copyOfRange(combined, IV_LENGTH, combined.length);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BIT_LENGTH, iv));
            byte[] plain = cipher.doFinal(cipherBytes);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (CYXYException e) {
            throw e;
        } catch (Exception e) {
            throw new CYXYException(500, "授权码解密失败，请检查 cyxy.mail.encrypt-key 是否与加密时一致");
        }
    }

    public static SecretKeySpec deriveKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new CYXYException(500, "服务端未配置 cyxy.mail.encrypt-key，请在 application-local.yml 中补充后再保存邮箱配置");
        }
        try {
            // 若本身是合法 32 字节 Base64 直接使用；否则用 SHA-256 派生固定 32 字节 AES-256 密钥，兼容任意长度口令
            byte[] decoded = null;
            try {
                byte[] candidate = Base64.getDecoder().decode(rawKey.trim());
                if (candidate.length == 32) {
                    decoded = candidate;
                }
            } catch (IllegalArgumentException ignored) {
                // 非 Base64，走 SHA-256 派生
            }
            byte[] keyBytes = decoded != null
                    ? decoded
                    : MessageDigest.getInstance("SHA-256").digest(rawKey.trim().getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (Exception e) {
            throw new CYXYException(500, "初始化加密密钥失败：" + e.getMessage());
        }
    }

    private SecretKeySpec resolveSecretKey() {
        return deriveKey(configuredKey);
    }
}
