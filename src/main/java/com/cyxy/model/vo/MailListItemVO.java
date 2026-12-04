package com.cyxy.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 邮件列表行 / 未读摘要共用 VO。
 */
@Data
public class MailListItemVO {

    private Long id;

    private String subject;

    private String fromName;

    private String fromAddress;

    private String snippet;

    private LocalDateTime receivedTime;

    private Boolean hasAttachment;

    private Integer attachmentCount;

    /** 当前登录用户视角下的已读态（按用户独立） */
    private Boolean isRead;

    private Boolean remoteSeenSynced;
}
