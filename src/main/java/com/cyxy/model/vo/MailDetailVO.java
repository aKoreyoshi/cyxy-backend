package com.cyxy.model.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 邮件详情 VO（含正文与附件元信息列表）。
 */
@Data
public class MailDetailVO {

    private Long id;

    private String subject;

    private String fromName;

    private String fromAddress;

    private String toAddresses;

    private LocalDateTime sentTime;

    private LocalDateTime receivedTime;

    private String contentHtml;

    private String contentText;

    private Boolean hasAttachment;

    private Integer attachmentCount;

    private Boolean isRead;

    private Boolean remoteSeenSynced;

    private List<AttachmentItem> attachments;

    @Data
    public static class AttachmentItem {
        private Long id;
        private String fileName;
        private String contentType;
        private Long fileSize;
    }
}
