package com.cyxy.utils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 邮件接收过滤规则匹配器（信头阶段先行过滤，未命中直接跳过不落库）。
 * 规则语义：
 * - filterEnabled != 1：接收全部邮件
 * - filterEnabled == 1：发件人白名单与主题关键词白名单采用 OR 逻辑（命中任一条即接收）
 *   - 发件人白名单支持精确邮箱（如 seller-notification@amazon.com）与域名通配（如 @amazon.com）
 *   - 主题关键词白名单不区分大小写，包含即命中
 * - 若开启过滤但两组白名单均为空：视为未配置有效白名单，默认全部接收，避免误拦所有邮件
 */
public final class MailFilterMatcher {

    private MailFilterMatcher() {
    }

    public static boolean matches(Integer filterEnabled,
                                  String filterSenders,
                                  String filterKeywords,
                                  String fromAddress,
                                  String subject) {
        if (!Integer.valueOf(1).equals(filterEnabled)) {
            return true;
        }
        List<String> senders = parseTokens(filterSenders);
        List<String> keywords = parseTokens(filterKeywords);
        if (senders.isEmpty() && keywords.isEmpty()) {
            return true;
        }

        String normalizedFrom = fromAddress == null ? "" : fromAddress.trim().toLowerCase(Locale.ROOT);
        for (String rule : senders) {
            String r = rule.toLowerCase(Locale.ROOT);
            if (r.startsWith("@")) {
                if (normalizedFrom.endsWith(r)) {
                    return true;
                }
            } else if (normalizedFrom.equals(r)) {
                return true;
            }
        }

        String normalizedSubject = subject == null ? "" : subject.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (normalizedSubject.contains(kw.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    public static List<String> parseTokens(String raw) {
        if (raw == null || raw.isBlank()) {
            return Collections.emptyList();
        }
        // 支持换行、英文逗号、中文逗号、分号分隔
        return Arrays.stream(raw.split("[\\r\\n,，;；]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
