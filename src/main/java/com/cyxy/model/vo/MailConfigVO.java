package com.cyxy.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 邮箱配置脱敏出参：永不下发明文授权码。
 */
@Data
public class MailConfigVO {

    private Long id;

    private String accountName;

    private String emailAddress;

    private Boolean hasAuthCode;

    private String authCodeMasked;

    private String imapHost;

    private Integer imapPort;

    private String folderName;

    private Integer enabled;

    private Integer syncIntervalMin;

    private Integer initialSyncDays;

    private Integer initialSyncLimit;

    private Integer filterEnabled;

    private String filterSenders;

    private String filterKeywords;

    private Long lastUid;

    private LocalDateTime lastSyncTime;

    private String lastSyncStatus;

    private String lastSyncError;
}
