package com.minicoze.server.openapi.util;

/*
生成sk-+32位（小写字母/数字随机数）密钥secret，
取前5位字符存数据库key_prefix（只前端展示）
secret+盐,sha56算出指纹入数据库key_hask
通过密钥跟数据库的key_hash比较判断来密钥对不对
 */

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

//创建apikeyutil的实例对象
@Component
public class ApiKeyUtil {

    //明文固定前缀
    private static final String SECRET_PREFIX = "sk-";

    //随机部分长度
    private static final int RANDOM_LENGTH = 32;

    //随机字符:小写字母+数字
    private static final char[] ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789".toCharArray();

    //前端展示前缀长度
    private static final int DISPLAY_PREFIX_LENGTH = 5;

    //脱敏后缀
    private static final String MASK_SUFFIX = "****";

    private final SecureRandom random = new SecureRandom();
    //apikeyutil自己的成员变量
    private final String salt;

    //将传入的盐簇内交给当前对象自己的成员变量salt保存起来
    public ApiKeyUtil(@Value("${minicoze.api-key.salt}") String salt) {//salt只在构造的时候赋值，之后永远不会被修改
        this.salt = salt;
    }

    /*生成明文apikey:sk-abcdefghij0123456789abcdefghij01
    明文前缀+36位字符中选32位
     */
    public String generateSecret() {
        StringBuilder sb = new StringBuilder(SECRET_PREFIX.length() + RANDOM_LENGTH);
        sb.append(SECRET_PREFIX);
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    //生成展示用前缀
    public String prefixOf(String secret) {
        requireSecret(secret);
        //截取0-min(前端展示前缀/secre长度)
        return secret.substring(0, Math.min(DISPLAY_PREFIX_LENGTH, secret.length()));
    }

    //脱敏前缀:sk-ab->sk-ab****
    public String mask(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return MASK_SUFFIX;
        }
        return prefix + MASK_SUFFIX;
    }

    //生成哈希入库key_hash
    public String hash(String secret) {
        requireSecret(secret);
        //将明文+盐拼接起来，转utf-8字节，做sha56哈希，再把哈希二进制转为16进制字符串返回
        String combine = secret + salt;
        byte[] combineBytes = combine.getBytes(StandardCharsets.UTF_8);
        byte[] hashBytes = sha256(combineBytes);
        String keyHash = HexFormat.of().formatHex(hashBytes);
        return keyHash;
    }

    private static byte[] sha256(byte[] combineBytes) {
        try {
            //拿到sha-256算法的实例对象，将传入的字节数组喂给哈希对象返回哈希结果byte[]
            return MessageDigest.getInstance("SHA-256").digest(combineBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
    }

    public boolean matches(String secret, String storedHash) {
        if (secret == null || storedHash == null || secret.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                hash(secret).getBytes(StandardCharsets.UTF_8),
                storedHash.getBytes(StandardCharsets.UTF_8)
        );
    }


    private static void requireSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "api key明文不能为空");
        }
    }

}
