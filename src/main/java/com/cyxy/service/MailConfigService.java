package com.cyxy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.cyxy.exception.CYXYException;
import com.cyxy.mapper.MailAccountMapper;
import com.cyxy.model.dto.MailConfigSaveDTO;
import com.cyxy.model.entity.MailAccount;
import com.cyxy.model.vo.MailActionVOs;
import com.cyxy.model.vo.MailConfigVO;
import com.cyxy.utils.ImapClientHelper;
import com.cyxy.utils.MailCryptoUtil;
import jakarta.mail.Folder;
import jakarta.mail.Store;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.springframework.stereotype.Service;

/**
 * 邮箱配置管理服务（仅超管可调用，由 /api/system/** 拦截器保护）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailConfigService {

    private final MailAccountMapper mailAccountMapper;
    private final MailCryptoUtil mailCryptoUtil;
    private final ImapClientHelper imapClientHelper;

    /** 获取主邮箱配置实体（使用 selectOne 规避 MyBatis-Plus 一级缓存脏引用） */
    public MailAccount getPrimaryAccount() {
        return mailAccountMapper.selectOne(
                new LambdaQueryWrapper<MailAccount>()
                        .orderByAsc(MailAccount::getId)
                        .last("LIMIT 1")
        );
    }

    /** 查询当前邮箱配置（脱敏返回，永不下发明文授权码） */
    public MailConfigVO getCurrentConfig() {
        MailAccount account = getPrimaryAccount();
        if (account == null) {
            return buildDefaultSkeleton();
        }
        return toVO(account);
    }

    /** 保存（新增或更新）主邮箱配置 */
    public MailConfigVO saveConfig(MailConfigSaveDTO dto) {
        if (dto == null) {
            throw new CYXYException(400, "请求参数不能为空");
        }
        String email = trimToEmpty(dto.getEmailAddress());
        if (email.isEmpty() || !email.contains("@")) {
            throw new CYXYException(400, "请输入有效的邮箱地址");
        }
        String accountName = trimToEmpty(dto.getAccountName());
        if (accountName.isEmpty()) {
            accountName = "163 运营主邮箱";
        }
        String imapHost = trimToEmpty(dto.getImapHost());
        if (imapHost.isEmpty()) {
            imapHost = "imap.163.com";
        }
        int imapPort = (dto.getImapPort() == null || dto.getImapPort() <= 0) ? 993 : dto.getImapPort();
        String folderName = trimToEmpty(dto.getFolderName());
        if (folderName.isEmpty()) {
            folderName = "INBOX";
        }
        int enabled = Integer.valueOf(0).equals(dto.getEnabled()) ? 0 : 1;
        int syncIntervalMin = clamp(dto.getSyncIntervalMin(), 1, 1440, 5);
        int initialSyncDays = clamp(dto.getInitialSyncDays(), 1, 365, 30);
        int initialSyncLimit = clamp(dto.getInitialSyncLimit(), 10, 1000, 200);
        int filterEnabled = Integer.valueOf(1).equals(dto.getFilterEnabled()) ? 1 : 0;

        MailAccount existing = getPrimaryAccount();
        String plainAuthCode = trimToEmpty(dto.getAuthCode());

        if (existing == null) {
            if (plainAuthCode.isEmpty()) {
                throw new CYXYException(400, "首次配置请填写 163 客户端授权码");
            }
            MailAccount entity = new MailAccount();
            entity.setAccountName(accountName);
            entity.setEmailAddress(email);
            entity.setAuthCodeEncrypted(mailCryptoUtil.encrypt(plainAuthCode));
            entity.setImapHost(imapHost);
            entity.setImapPort(imapPort);
            entity.setFolderName(folderName);
            entity.setEnabled(enabled);
            entity.setSyncIntervalMin(syncIntervalMin);
            entity.setInitialSyncDays(initialSyncDays);
            entity.setInitialSyncLimit(initialSyncLimit);
            entity.setFilterEnabled(filterEnabled);
            entity.setFilterSenders(normalizeNullableText(dto.getFilterSenders()));
            entity.setFilterKeywords(normalizeNullableText(dto.getFilterKeywords()));
            entity.setLastUid(0L);
            mailAccountMapper.insert(entity);
            return toVO(getPrimaryAccount());
        }

        // 若更换了邮箱地址或文件夹，重置游标以免跨账号 UID 错乱
        boolean mailboxChanged = !email.equalsIgnoreCase(existing.getEmailAddress())
                || !folderName.equals(existing.getFolderName());

        existing.setAccountName(accountName);
        existing.setEmailAddress(email);
        if (!plainAuthCode.isEmpty()) {
            existing.setAuthCodeEncrypted(mailCryptoUtil.encrypt(plainAuthCode));
        }
        existing.setImapHost(imapHost);
        existing.setImapPort(imapPort);
        existing.setFolderName(folderName);
        existing.setEnabled(enabled);
        existing.setSyncIntervalMin(syncIntervalMin);
        existing.setInitialSyncDays(initialSyncDays);
        existing.setInitialSyncLimit(initialSyncLimit);
        existing.setFilterEnabled(filterEnabled);
        existing.setFilterSenders(normalizeNullableText(dto.getFilterSenders()));
        existing.setFilterKeywords(normalizeNullableText(dto.getFilterKeywords()));
        if (mailboxChanged) {
            existing.setUidValidity(null);
            existing.setLastUid(0L);
        }
        mailAccountMapper.updateById(existing);
        return toVO(getPrimaryAccount());
    }

    /** 测试 163 IMAP 连通性（验证 SSL + IMAP ID + 文件夹可读性） */
    public MailActionVOs.TestResultVO testConnection(MailConfigSaveDTO dto) {
        MailAccount existing = getPrimaryAccount();
        String email = (dto != null && !trimToEmpty(dto.getEmailAddress()).isEmpty())
                ? trimToEmpty(dto.getEmailAddress())
                : (existing != null ? existing.getEmailAddress() : "");
        if (email.isEmpty()) {
            throw new CYXYException(400, "请先填写邮箱地址");
        }
        String host = (dto != null && !trimToEmpty(dto.getImapHost()).isEmpty())
                ? trimToEmpty(dto.getImapHost())
                : (existing != null ? existing.getImapHost() : "imap.163.com");
        int port = (dto != null && dto.getImapPort() != null && dto.getImapPort() > 0)
                ? dto.getImapPort()
                : (existing != null && existing.getImapPort() != null ? existing.getImapPort() : 993);
        String folderName = (dto != null && !trimToEmpty(dto.getFolderName()).isEmpty())
                ? trimToEmpty(dto.getFolderName())
                : (existing != null ? existing.getFolderName() : "INBOX");

        String plainAuthCode = dto != null ? trimToEmpty(dto.getAuthCode()) : "";
        if (plainAuthCode.isEmpty()) {
            if (existing == null || existing.getAuthCodeEncrypted() == null || existing.getAuthCodeEncrypted().isBlank()) {
                throw new CYXYException(400, "请填写客户端授权码后再测试连接");
            }
            plainAuthCode = mailCryptoUtil.decrypt(existing.getAuthCodeEncrypted());
        }

        Store store = null;
        IMAPFolder folder = null;
        try {
            store = imapClientHelper.connect(host, port, email, plainAuthCode);
            folder = imapClientHelper.openFolder(store, folderName, Folder.READ_ONLY);
            int count = folder.getMessageCount();
            return new MailActionVOs.TestResultVO(true, "连接成功，文件夹 " + folderName + " 可正常访问", count);
        } catch (CYXYException e) {
            return new MailActionVOs.TestResultVO(false, e.getMessage(), null);
        } catch (Exception e) {
            log.warn("测试 163 IMAP 连接失败：{}", e.getMessage());
            return new MailActionVOs.TestResultVO(false, "连接失败：" + e.getMessage(), null);
        } finally {
            imapClientHelper.closeQuietly(folder, store);
        }
    }

    private MailConfigVO buildDefaultSkeleton() {
        MailConfigVO vo = new MailConfigVO();
        vo.setAccountName("163 运营主邮箱");
        vo.setEmailAddress("");
        vo.setHasAuthCode(false);
        vo.setAuthCodeMasked("");
        vo.setImapHost("imap.163.com");
        vo.setImapPort(993);
        vo.setFolderName("INBOX");
        vo.setEnabled(1);
        vo.setSyncIntervalMin(5);
        vo.setInitialSyncDays(30);
        vo.setInitialSyncLimit(200);
        vo.setFilterEnabled(0);
        vo.setFilterSenders("");
        vo.setFilterKeywords("");
        vo.setLastUid(0L);
        return vo;
    }

    private MailConfigVO toVO(MailAccount a) {
        MailConfigVO vo = new MailConfigVO();
        vo.setId(a.getId());
        vo.setAccountName(a.getAccountName());
        vo.setEmailAddress(a.getEmailAddress());
        boolean hasCode = a.getAuthCodeEncrypted() != null && !a.getAuthCodeEncrypted().isBlank();
        vo.setHasAuthCode(hasCode);
        vo.setAuthCodeMasked(hasCode ? "••••••••••••" : "");
        vo.setImapHost(a.getImapHost());
        vo.setImapPort(a.getImapPort());
        vo.setFolderName(a.getFolderName());
        vo.setEnabled(a.getEnabled());
        vo.setSyncIntervalMin(a.getSyncIntervalMin());
        vo.setInitialSyncDays(a.getInitialSyncDays());
        vo.setInitialSyncLimit(a.getInitialSyncLimit());
        vo.setFilterEnabled(a.getFilterEnabled());
        vo.setFilterSenders(a.getFilterSenders() == null ? "" : a.getFilterSenders());
        vo.setFilterKeywords(a.getFilterKeywords() == null ? "" : a.getFilterKeywords());
        vo.setLastUid(a.getLastUid());
        vo.setLastSyncTime(a.getLastSyncTime());
        vo.setLastSyncStatus(a.getLastSyncStatus());
        vo.setLastSyncError(a.getLastSyncError());
        return vo;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String normalizeNullableText(String s) {
        return s == null ? "" : s.trim();
    }

    private static int clamp(Integer val, int min, int max, int def) {
        if (val == null) return def;
        return Math.max(min, Math.min(max, val));
    }
}
