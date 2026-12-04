package com.cyxy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.cyxy.exception.CYXYException;
import com.cyxy.mapper.MailAccountMapper;
import com.cyxy.mapper.MailAttachmentMapper;
import com.cyxy.mapper.MailMessageMapper;
import com.cyxy.model.entity.MailAccount;
import com.cyxy.model.entity.MailAttachment;
import com.cyxy.model.entity.MailMessage;
import com.cyxy.model.vo.MailActionVOs;
import com.cyxy.utils.ImapClientHelper;
import com.cyxy.utils.MailCryptoUtil;
import com.cyxy.utils.MailFilterMatcher;
import jakarta.annotation.PreDestroy;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 网易 163 邮件增量同步与异步回写 \Seen 服务。
 * 核心设计：
 * 1) 按 accountId 加内存防重入锁，避免定时任务与手动点击并发连 163 触发限流。
 * 2) 信头先行 Fetch（ENVELOPE + UID），先过 MailFilterMatcher 白名单；未命中不拉正文也不入库，但照常推进 last_uid。
 * 3) 反向同步 163 \Seen 走单线程异步队列，容错不阻塞前端已读操作。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailSyncService {

    private final MailAccountMapper mailAccountMapper;
    private final MailMessageMapper mailMessageMapper;
    private final MailAttachmentMapper mailAttachmentMapper;
    private final MailConfigService mailConfigService;
    private final MailCryptoUtil mailCryptoUtil;
    private final ImapClientHelper imapClientHelper;

    private final ConcurrentHashMap<Long, AtomicBoolean> syncLocks = new ConcurrentHashMap<>();

    private final ExecutorService seenSyncExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cyxy-mail-seen-sync");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        seenSyncExecutor.shutdownNow();
    }

    /** 手动触发主邮箱同步（由 Controller 调用） */
    public MailActionVOs.SyncResultVO syncPrimaryManual(boolean resetCursor) {
        MailAccount account = mailConfigService.getPrimaryAccount();
        if (account == null) {
            throw new CYXYException(400, "尚未配置网易 163 邮箱，请先在「系统管理 → 邮箱配置」完成设置");
        }
        return syncAccount(account, resetCursor, true);
    }

    /** 执行单账号增量同步；manual=true 时遇到锁直接提示，定时任务遇到锁静默跳过 */
    public MailActionVOs.SyncResultVO syncAccount(MailAccount account, boolean resetCursor, boolean manual) {
        AtomicBoolean lock = syncLocks.computeIfAbsent(account.getId(), k -> new AtomicBoolean(false));
        if (!lock.compareAndSet(false, true)) {
            if (manual) {
                throw new CYXYException(400, "邮箱正在同步中，请稍后再试");
            }
            return new MailActionVOs.SyncResultVO(0, 0, LocalDateTime.now(ImapClientHelper.BEIJING_ZONE));
        }

        Store store = null;
        IMAPFolder folder = null;
        LocalDateTime now = LocalDateTime.now(ImapClientHelper.BEIJING_ZONE);
        int fetchedCount = 0;
        int skippedCount = 0;

        try {
            String authCode = mailCryptoUtil.decrypt(account.getAuthCodeEncrypted());
            store = imapClientHelper.connect(account.getImapHost(), account.getImapPort(), account.getEmailAddress(), authCode);
            folder = imapClientHelper.openFolder(store, account.getFolderName(), Folder.READ_ONLY);

            long currentUidValidity = folder.getUIDValidity();
            long lastUid = account.getLastUid() == null ? 0L : account.getLastUid();
            boolean needInitialScan = resetCursor
                    || lastUid <= 0L
                    || account.getUidValidity() == null
                    || !account.getUidValidity().equals(currentUidValidity);

            Message[] candidates;
            if (needInitialScan) {
                int days = account.getInitialSyncDays() == null ? 30 : account.getInitialSyncDays();
                int limit = account.getInitialSyncLimit() == null ? 200 : account.getInitialSyncLimit();
                Calendar cal = Calendar.getInstance();
                cal.add(Calendar.DAY_OF_MONTH, -days);
                Date sinceDate = cal.getTime();
                Message[] searched = folder.search(new ReceivedDateTerm(ComparisonTerm.GE, sinceDate));
                if (searched.length > limit) {
                    // 取最新的 limit 封
                    candidates = Arrays.copyOfRange(searched, searched.length - limit, searched.length);
                } else {
                    candidates = searched;
                }
            } else {
                candidates = folder.getMessagesByUID(lastUid + 1, UIDFolder.LASTUID);
            }

            long maxScannedUid = needInitialScan ? 0L : lastUid;

            if (candidates != null && candidates.length > 0) {
                // 批量预拉信头与 UID，避免逐封网络往返
                FetchProfile fp = new FetchProfile();
                fp.add(FetchProfile.Item.ENVELOPE);
                fp.add(UIDFolder.FetchProfileItem.UID);
                folder.fetch(candidates, fp);

                for (Message msg : candidates) {
                    if (msg == null) continue;
                    long uid = folder.getUID(msg);
                    if (uid <= 0) continue;
                    if (!needInitialScan && uid <= lastUid) continue;
                    if (uid > maxScannedUid) {
                        maxScannedUid = uid;
                    }

                    String subject = ImapClientHelper.decodeTextSafe(msg.getSubject());
                    ImapClientHelper.SenderInfo sender = imapClientHelper.extractSender(msg);

                    // 信头先行过滤：未命中直接跳过，不拉正文也不入库
                    if (!MailFilterMatcher.matches(
                            account.getFilterEnabled(),
                            account.getFilterSenders(),
                            account.getFilterKeywords(),
                            sender.address(),
                            subject)) {
                        skippedCount++;
                        continue;
                    }

                    // 幂等检查：重拉游标时已入库的邮件跳过
                    Long existCount = mailMessageMapper.selectCount(
                            new LambdaQueryWrapper<MailMessage>()
                                    .eq(MailMessage::getAccountId, account.getId())
                                    .eq(MailMessage::getImapUid, uid)
                    );
                    if (existCount != null && existCount > 0) {
                        continue;
                    }

                    // 命中白名单：解析正文与附件元信息（不下载附件字节）
                    ImapClientHelper.ParsedContent parsed = imapClientHelper.parseContent(msg);
                    MailMessage entity = new MailMessage();
                    entity.setAccountId(account.getId());
                    entity.setImapUid(uid);
                    String[] msgIds = msg.getHeader("Message-ID");
                    if (msgIds != null && msgIds.length > 0) {
                        String mid = msgIds[0];
                        entity.setMessageId(mid.length() > 250 ? mid.substring(0, 250) : mid);
                    }
                    entity.setSubject(subject.length() > 500 ? subject.substring(0, 500) : subject);
                    entity.setFromName(truncate(sender.name(), 120));
                    entity.setFromAddress(truncate(sender.address(), 120));
                    entity.setToAddresses(imapClientHelper.extractRecipients(msg));
                    entity.setSentTime(msg.getSentDate() != null ? ImapClientHelper.toBeijingDateTime(msg.getSentDate()) : null);
                    Date recv = msg.getReceivedDate() != null ? msg.getReceivedDate() : msg.getSentDate();
                    entity.setReceivedTime(ImapClientHelper.toBeijingDateTime(recv));
                    entity.setSnippet(truncate(parsed.snippet(), 290));
                    entity.setContentHtml(parsed.html());
                    entity.setContentText(parsed.text());
                    int attachCount = parsed.attachments().size();
                    entity.setHasAttachment(attachCount > 0 ? 1 : 0);
                    entity.setAttachmentCount(attachCount);
                    entity.setRemoteSeenSynced(0);
                    mailMessageMapper.insert(entity);

                    for (ImapClientHelper.AttachmentMeta meta : parsed.attachments()) {
                        MailAttachment att = new MailAttachment();
                        att.setMailId(entity.getId());
                        att.setPartIndex(meta.partIndex());
                        att.setFileName(truncate(meta.fileName(), 250));
                        att.setContentType(truncate(meta.contentType(), 120));
                        att.setFileSize(meta.fileSize());
                        mailAttachmentMapper.insert(att);
                    }
                    fetchedCount++;
                }
            }

            now = LocalDateTime.now(ImapClientHelper.BEIJING_ZONE);
            // 用 LambdaUpdateWrapper 清空 last_sync_error 为 NULL（updateById 会跳过 null）
            mailAccountMapper.update(null, new LambdaUpdateWrapper<MailAccount>()
                    .eq(MailAccount::getId, account.getId())
                    .set(MailAccount::getUidValidity, currentUidValidity)
                    .set(MailAccount::getLastUid, Math.max(maxScannedUid, needInitialScan ? maxScannedUid : lastUid))
                    .set(MailAccount::getLastSyncTime, now)
                    .set(MailAccount::getLastSyncStatus, "SUCCESS")
                    .set(MailAccount::getLastSyncError, null)
            );
            log.info("网易 163 同步完成 [{}]：新增 {} 封，过滤跳过 {} 封", account.getEmailAddress(), fetchedCount, skippedCount);
            return new MailActionVOs.SyncResultVO(fetchedCount, skippedCount, now);
        } catch (Exception e) {
            String errMsg = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 500);
            now = LocalDateTime.now(ImapClientHelper.BEIJING_ZONE);
            mailAccountMapper.update(null, new LambdaUpdateWrapper<MailAccount>()
                    .eq(MailAccount::getId, account.getId())
                    .set(MailAccount::getLastSyncTime, now)
                    .set(MailAccount::getLastSyncStatus, "FAIL")
                    .set(MailAccount::getLastSyncError, errMsg)
            );
            log.warn("网易 163 同步失败 [{}]：{}", account.getEmailAddress(), errMsg);
            if (manual) {
                throw new CYXYException(500, "同步 163 邮箱失败：" + errMsg);
            }
            return new MailActionVOs.SyncResultVO(0, 0, now);
        } finally {
            imapClientHelper.closeQuietly(folder, store);
            lock.set(false);
        }
    }

    /**
     * 异步将指定邮件在 163 服务器标记为 \Seen（仅处理 remote_seen_synced = 0 的邮件，避免重复连接）。
     */
    public void submitMarkSeenAsync(List<Long> mailIds) {
        if (mailIds == null || mailIds.isEmpty()) {
            return;
        }
        List<Long> copy = new ArrayList<>(mailIds);
        seenSyncExecutor.submit(() -> {
            try {
                List<MailMessage> pending = mailMessageMapper.selectList(
                        new LambdaQueryWrapper<MailMessage>()
                                .in(MailMessage::getId, copy)
                                .eq(MailMessage::getRemoteSeenSynced, 0)
                                .select(MailMessage::getId, MailMessage::getAccountId, MailMessage::getImapUid)
                );
                if (pending.isEmpty()) {
                    return;
                }
                Long accountId = pending.get(0).getAccountId();
                MailAccount account = mailAccountMapper.selectOne(
                        new LambdaQueryWrapper<MailAccount>().eq(MailAccount::getId, accountId)
                );
                if (account == null) {
                    return;
                }
                String authCode = mailCryptoUtil.decrypt(account.getAuthCodeEncrypted());
                List<Long> uids = pending.stream().map(MailMessage::getImapUid).toList();
                imapClientHelper.markSeenOnRemote(
                        account.getImapHost(),
                        account.getImapPort(),
                        account.getEmailAddress(),
                        authCode,
                        account.getFolderName(),
                        uids
                );
                List<Long> syncedIds = pending.stream().map(MailMessage::getId).toList();
                mailMessageMapper.update(null, new LambdaUpdateWrapper<MailMessage>()
                        .in(MailMessage::getId, syncedIds)
                        .set(MailMessage::getRemoteSeenSynced, 1)
                );
                log.debug("已异步回写 163 已读标记：{} 封", syncedIds.size());
            } catch (Exception e) {
                log.warn("异步回写 163 已读标记失败（不影响本地已读状态）：{}", e.getMessage());
            }
        });
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return null;
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }
}
