package com.cyxy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.cyxy.exception.CYXYException;
import com.cyxy.mapper.MailAccountMapper;
import com.cyxy.mapper.MailAttachmentMapper;
import com.cyxy.mapper.MailMessageMapper;
import com.cyxy.mapper.MailUserReadMapper;
import com.cyxy.model.entity.MailAccount;
import com.cyxy.model.entity.MailAttachment;
import com.cyxy.model.entity.MailMessage;
import com.cyxy.model.entity.MailUserRead;
import com.cyxy.model.vo.MailActionVOs;
import com.cyxy.model.vo.MailDetailVO;
import com.cyxy.model.vo.MailListItemVO;
import com.cyxy.utils.ImapClientHelper;
import com.cyxy.utils.MailCryptoUtil;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 邮件列表、未读汇总、详情查看、按用户独立已读/未读与附件按需下载服务。
 */
@Service
@RequiredArgsConstructor
public class MailService {

    private final MailMessageMapper mailMessageMapper;
    private final MailAttachmentMapper mailAttachmentMapper;
    private final MailUserReadMapper mailUserReadMapper;
    private final MailAccountMapper mailAccountMapper;
    private final MailConfigService mailConfigService;
    private final MailSyncService mailSyncService;
    private final MailCryptoUtil mailCryptoUtil;
    private final ImapClientHelper imapClientHelper;

    /**
     * 轻量未读汇总（顶栏角标/悬浮列表 + 首页工作区卡片 + 60s 轮询共用）。
     */
    public MailActionVOs.UnreadSummaryVO getUnreadSummary(Long userId, int limit) {
        // 放宽单次返回上限至 200（只查轻量摘要字段，不查大文本正文），
        // 供首页「未读信息」固定 5 行可视高度窗口内滚动查看全部未读邮件。
        int safeLimit = Math.max(1, Math.min(200, limit));
        String notReadSql = "NOT EXISTS (SELECT 1 FROM mail_user_read r WHERE r.mail_id = mail_message.id AND r.user_id = {0})";

        Long unreadCount = mailMessageMapper.selectCount(
                new LambdaQueryWrapper<MailMessage>().apply(notReadSql, userId)
        );
        List<MailMessage> recent = mailMessageMapper.selectList(
                new LambdaQueryWrapper<MailMessage>()
                        .apply(notReadSql, userId)
                        .select(MailMessage::getId, MailMessage::getSubject, MailMessage::getFromName,
                                MailMessage::getFromAddress, MailMessage::getSnippet, MailMessage::getReceivedTime,
                                MailMessage::getHasAttachment, MailMessage::getAttachmentCount, MailMessage::getRemoteSeenSynced)
                        .orderByDesc(MailMessage::getReceivedTime)
                        .orderByDesc(MailMessage::getId)
                        .last("LIMIT " + safeLimit)
        );
        List<MailListItemVO> items = recent.stream().map(m -> toListItemVO(m, false)).toList();
        MailAccount account = mailConfigService.getPrimaryAccount();
        return new MailActionVOs.UnreadSummaryVO(
                unreadCount == null ? 0L : unreadCount,
                items,
                account != null ? account.getLastSyncTime() : null,
                account != null ? account.getAccountName() : null
        );
    }

    /**
     * 分页查询邮件列表（返回 LinkedHashMap 保持 rows / total / pageNumber / pageSize 驼峰键，与产品列表一致）。
     */
    public Map<String, Object> listMails(Long userId,
                                         int pageNumber,
                                         int pageSize,
                                         String keyword,
                                         String readStatus,
                                         Boolean hasAttachment) {
        int safePage = Math.max(1, pageNumber);
        int safeSize = Math.max(1, Math.min(100, pageSize));

        LambdaQueryWrapper<MailMessage> wrapper = new LambdaQueryWrapper<MailMessage>()
                // 列表不查大字段 content_html / content_text，减轻内存与网络开销
                .select(MailMessage::getId, MailMessage::getSubject, MailMessage::getFromName,
                        MailMessage::getFromAddress, MailMessage::getSnippet, MailMessage::getReceivedTime,
                        MailMessage::getHasAttachment, MailMessage::getAttachmentCount, MailMessage::getRemoteSeenSynced)
                .orderByDesc(MailMessage::getReceivedTime)
                .orderByDesc(MailMessage::getId);

        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(MailMessage::getSubject, kw)
                    .or().like(MailMessage::getFromName, kw)
                    .or().like(MailMessage::getFromAddress, kw)
                    .or().like(MailMessage::getSnippet, kw));
        }
        if ("UNREAD".equalsIgnoreCase(readStatus)) {
            wrapper.apply("NOT EXISTS (SELECT 1 FROM mail_user_read r WHERE r.mail_id = mail_message.id AND r.user_id = {0})", userId);
        } else if ("READ".equalsIgnoreCase(readStatus)) {
            wrapper.apply("EXISTS (SELECT 1 FROM mail_user_read r WHERE r.mail_id = mail_message.id AND r.user_id = {0})", userId);
        }
        if (Boolean.TRUE.equals(hasAttachment)) {
            wrapper.eq(MailMessage::getHasAttachment, 1);
        }

        Page<MailMessage> page = mailMessageMapper.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<MailMessage> records = page.getRecords();

        Set<Long> readIdSet = Collections.emptySet();
        if (!records.isEmpty()) {
            List<Long> ids = records.stream().map(MailMessage::getId).toList();
            readIdSet = new HashSet<>(mailUserReadMapper.selectReadMailIds(userId, ids));
        }

        final Set<Long> finalReadSet = readIdSet;
        List<MailListItemVO> rows = records.stream()
                .map(m -> toListItemVO(m, finalReadSet.contains(m.getId())))
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("total", page.getTotal());
        result.put("pageNumber", safePage);
        result.put("pageSize", safeSize);
        return result;
    }

    /** 查看邮件详情；autoRead=true 时自动为当前用户标已读并异步回写 163 \Seen */
    public MailDetailVO getDetail(Long userId, Long mailId, boolean autoRead) {
        if (mailId == null) {
            throw new CYXYException(400, "邮件 ID 不能为空");
        }
        MailMessage msg = mailMessageMapper.selectOne(
                new LambdaQueryWrapper<MailMessage>().eq(MailMessage::getId, mailId)
        );
        if (msg == null) {
            throw new CYXYException(404, "邮件不存在");
        }

        boolean isRead;
        if (autoRead) {
            markRead(userId, List.of(mailId));
            isRead = true;
        } else {
            Long cnt = mailUserReadMapper.selectCount(
                    new LambdaQueryWrapper<MailUserRead>()
                            .eq(MailUserRead::getMailId, mailId)
                            .eq(MailUserRead::getUserId, userId)
            );
            isRead = cnt != null && cnt > 0;
        }

        List<MailAttachment> attachments = mailAttachmentMapper.selectList(
                new LambdaQueryWrapper<MailAttachment>()
                        .eq(MailAttachment::getMailId, mailId)
                        .orderByAsc(MailAttachment::getPartIndex)
        );

        MailDetailVO vo = new MailDetailVO();
        vo.setId(msg.getId());
        vo.setSubject(msg.getSubject());
        vo.setFromName(msg.getFromName());
        vo.setFromAddress(msg.getFromAddress());
        vo.setToAddresses(msg.getToAddresses());
        vo.setSentTime(msg.getSentTime());
        vo.setReceivedTime(msg.getReceivedTime());
        vo.setContentHtml(msg.getContentHtml());
        vo.setContentText(msg.getContentText());
        vo.setHasAttachment(Integer.valueOf(1).equals(msg.getHasAttachment()));
        vo.setAttachmentCount(msg.getAttachmentCount() == null ? 0 : msg.getAttachmentCount());
        vo.setIsRead(isRead);
        vo.setRemoteSeenSynced(Integer.valueOf(1).equals(msg.getRemoteSeenSynced()));
        vo.setAttachments(attachments.stream().map(a -> {
            MailDetailVO.AttachmentItem item = new MailDetailVO.AttachmentItem();
            item.setId(a.getId());
            item.setFileName(a.getFileName());
            item.setContentType(a.getContentType());
            item.setFileSize(a.getFileSize());
            return item;
        }).toList());
        return vo;
    }

    /** 批量标为已读（当前用户独立写入 + 异步回写 163 \Seen） */
    public void markRead(Long userId, List<Long> mailIds) {
        if (mailIds == null || mailIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(ImapClientHelper.BEIJING_ZONE);
        for (Long id : mailIds) {
            if (id != null) {
                mailUserReadMapper.insertIgnore(id, userId, now);
            }
        }
        mailSyncService.submitMarkSeenAsync(mailIds);
    }

    /** 批量标为未读（仅删本地当前用户记录，按约定不回写 163） */
    public void markUnread(Long userId, List<Long> mailIds) {
        if (mailIds == null || mailIds.isEmpty()) {
            return;
        }
        mailUserReadMapper.delete(
                new LambdaQueryWrapper<MailUserRead>()
                        .eq(MailUserRead::getUserId, userId)
                        .in(MailUserRead::getMailId, mailIds)
        );
    }

    /** 一键全部标为已读（当前用户所有未读邮件 + 异步批量回写 163 \Seen） */
    public int markAllRead(Long userId) {
        List<MailMessage> unread = mailMessageMapper.selectList(
                new LambdaQueryWrapper<MailMessage>()
                        .apply("NOT EXISTS (SELECT 1 FROM mail_user_read r WHERE r.mail_id = mail_message.id AND r.user_id = {0})", userId)
                        .select(MailMessage::getId)
        );
        if (unread.isEmpty()) {
            return 0;
        }
        List<Long> ids = unread.stream().map(MailMessage::getId).toList();
        markRead(userId, ids);
        return ids.size();
    }

    /** 按需流式下载附件（直接从 163 IMAP 读取并写入响应流，零磁盘占用） */
    public void downloadAttachment(Long attachmentId, HttpServletResponse response) throws IOException {
        if (attachmentId == null) {
            throw new CYXYException(400, "附件 ID 不能为空");
        }
        MailAttachment att = mailAttachmentMapper.selectOne(
                new LambdaQueryWrapper<MailAttachment>().eq(MailAttachment::getId, attachmentId)
        );
        if (att == null) {
            throw new CYXYException(404, "附件记录不存在");
        }
        MailMessage msg = mailMessageMapper.selectOne(
                new LambdaQueryWrapper<MailMessage>()
                        .eq(MailMessage::getId, att.getMailId())
                        .select(MailMessage::getId, MailMessage::getAccountId, MailMessage::getImapUid)
        );
        if (msg == null) {
            throw new CYXYException(404, "所属邮件不存在");
        }
        MailAccount account = mailAccountMapper.selectOne(
                new LambdaQueryWrapper<MailAccount>().eq(MailAccount::getId, msg.getAccountId())
        );
        if (account == null) {
            throw new CYXYException(500, "所属邮箱配置不存在");
        }

        String authCode = mailCryptoUtil.decrypt(account.getAuthCodeEncrypted());
        String encodedName = ImapClientHelper.encodeDownloadFileName(att.getFileName());
        String contentType = (att.getContentType() == null || att.getContentType().isBlank())
                ? "application/octet-stream" : att.getContentType();

        response.setContentType(contentType);
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encodedName);
        imapClientHelper.streamAttachment(
                account.getImapHost(),
                account.getImapPort(),
                account.getEmailAddress(),
                authCode,
                account.getFolderName(),
                msg.getImapUid(),
                att.getPartIndex(),
                response.getOutputStream()
        );
    }

    private MailListItemVO toListItemVO(MailMessage m, boolean isRead) {
        MailListItemVO vo = new MailListItemVO();
        vo.setId(m.getId());
        vo.setSubject(m.getSubject());
        vo.setFromName(m.getFromName());
        vo.setFromAddress(m.getFromAddress());
        vo.setSnippet(m.getSnippet());
        vo.setReceivedTime(m.getReceivedTime());
        vo.setHasAttachment(Integer.valueOf(1).equals(m.getHasAttachment()));
        vo.setAttachmentCount(m.getAttachmentCount() == null ? 0 : m.getAttachmentCount());
        vo.setIsRead(isRead);
        vo.setRemoteSeenSynced(Integer.valueOf(1).equals(m.getRemoteSeenSynced()));
        return vo;
    }
}
