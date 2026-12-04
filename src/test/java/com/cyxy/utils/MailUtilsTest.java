package com.cyxy.utils;

import com.cyxy.exception.CYXYException;
import org.junit.jupiter.api.Test;

import javax.crypto.spec.SecretKeySpec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 网易 163 邮箱工具类单测：覆盖 AES-GCM 加解密与信头白名单过滤规则。
 */
class MailUtilsTest {

    @Test
    void cryptoRoundTripAndRandomIv() {
        MailCryptoUtil util = new MailCryptoUtil("");
        SecretKeySpec key = MailCryptoUtil.deriveKey("cyxy-test-secret-key-for-unit-tests");
        String plain = "AB12CD34EF56GH78";

        String c1 = util.encryptWithKey(plain, key);
        String c2 = util.encryptWithKey(plain, key);
        assertNotEquals(c1, c2, "每次加密应使用随机 IV，密文不可重复");
        assertEquals(plain, util.decryptWithKey(c1, key));
        assertEquals(plain, util.decryptWithKey(c2, key));

        SecretKeySpec wrongKey = MailCryptoUtil.deriveKey("another-wrong-key");
        assertThrows(CYXYException.class, () -> util.decryptWithKey(c1, wrongKey));
    }

    @Test
    void filterMatcherDisabledAllowsAll() {
        assertTrue(MailFilterMatcher.matches(0, "@amazon.com", "FBA", "spam@random.cn", "推广广告"));
    }

    @Test
    void filterMatcherSenderAndKeywordOrLogic() {
        String senders = "@amazon.com\nservice@sf-international.com";
        String keywords = "FBA, 结算, 清关";

        // 命中域名通配
        assertTrue(MailFilterMatcher.matches(1, senders, keywords, "seller-performance@amazon.com", "Account Notice"));
        // 命中精确发件人（忽略大小写）
        assertTrue(MailFilterMatcher.matches(1, senders, keywords, "SERVICE@SF-INTERNATIONAL.COM", "包裹状态"));
        // 未命中发件人，但命中主题关键词（不区分大小写）
        assertTrue(MailFilterMatcher.matches(1, senders, keywords, "someone@163.com", "最新 fba 货件提醒"));
        // 均未命中 → 拦截
        assertFalse(MailFilterMatcher.matches(1, senders, keywords, "promo@jd.com", "双十二大促优惠券"));
        // 开启过滤但规则全空 → 默认放行，避免误拦
        assertTrue(MailFilterMatcher.matches(1, "", "   ", "anyone@example.com", "Hello"));
    }
}
