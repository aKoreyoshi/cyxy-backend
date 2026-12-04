package com.cyxy.model.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 轻量记录型 VO 集合：未读汇总、同步结果、测试连接结果。
 */
public final class MailActionVOs {

    private MailActionVOs() {
    }

    public record UnreadSummaryVO(long unreadCount, List<MailListItemVO> items, LocalDateTime lastSyncTime, String accountName) {
    }

    public record SyncResultVO(int fetchedCount, int skippedCount, LocalDateTime syncTime) {
    }

    public record TestResultVO(boolean ok, String message, Integer inboxCount) {
    }
}
