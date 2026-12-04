package com.cyxy.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 已入库邮件表（mail_message）。
 * 按 (account_id, imap_uid) 唯一幂等入库；不存附件字节，仅记录 has_attachment / attachment_count。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mail_message")
public class MailMessage extends BaseEntity {

    private Long accountId;

    private Long imapUid;

    private String messageId;

    private String subject;

    private String fromName;

    private String fromAddress;

    private String toAddresses;

    private LocalDateTime sentTime;

    private LocalDateTime receivedTime;

    private String snippet;

    private String contentHtml;

    private String contentText;

    private Integer hasAttachment;

    private Integer attachmentCount;

    /** 是否已向 163 回写过 \Seen：1 已回写则无需其他用户再次连 163 */
    private Integer remoteSeenSynced;
}
