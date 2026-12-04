package com.cyxy.service;

import com.cyxy.model.entity.MailAccount;
import com.cyxy.utils.ImapClientHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 网易 163 邮箱定时增量拉取调度器。
 * 每分钟轮询一次配置，按账号的 sync_interval_min 动态决定是否执行，
 * 这样在「邮箱配置」页修改同步频率后无需重启后端即可生效。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MailSyncScheduler {

    private final MailConfigService mailConfigService;
    private final MailSyncService mailSyncService;

    @Value("${cyxy.mail.scheduler-enabled:true}")
    private boolean schedulerEnabled;

    @Scheduled(fixedDelay = 60_000L, initialDelay = 30_000L)
    public void pollAndSync() {
        if (!schedulerEnabled) {
            return;
        }
        try {
            MailAccount account = mailConfigService.getPrimaryAccount();
            if (account == null || !Integer.valueOf(1).equals(account.getEnabled())) {
                return;
            }
            int intervalMin = (account.getSyncIntervalMin() == null || account.getSyncIntervalMin() < 1)
                    ? 5 : account.getSyncIntervalMin();
            LocalDateTime lastSync = account.getLastSyncTime();
            LocalDateTime now = LocalDateTime.now(ImapClientHelper.BEIJING_ZONE);
            if (lastSync != null && Duration.between(lastSync, now).toMinutes() < intervalMin) {
                return;
            }
            mailSyncService.syncAccount(account, false, false);
        } catch (Exception e) {
            log.warn("定时同步邮件任务异常：{}", e.getMessage());
        }
    }
}
