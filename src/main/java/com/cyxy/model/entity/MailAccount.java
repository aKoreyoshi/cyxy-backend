package com.cyxy.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 邮箱账号与同步/过滤配置表（mail_account）。
 * 预留多账号结构，一期界面管理主启用账号；客户端授权码经 AES-GCM 加密后落库。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mail_account")
public class MailAccount extends BaseEntity {

    private String accountName;

    private String emailAddress;

    private String authCodeEncrypted;

    private String imapHost;

    private Integer imapPort;

    private String folderName;

    /** 1 启用定时同步 / 0 停用 */
    private Integer enabled;

    /** 定时同步间隔（分钟） */
    private Integer syncIntervalMin;

    /** 首次同步回溯天数 */
    private Integer initialSyncDays;

    /** 首次同步最大封数上限 */
    private Integer initialSyncLimit;

    /** 是否启用接收过滤：1 启用 / 0 接收全部 */
    private Integer filterEnabled;

    /** 发件人白名单（换行或逗号分隔，支持精确邮箱与 @域名） */
    private String filterSenders;

    /** 主题关键词白名单（换行或逗号分隔，不区分大小写） */
    private String filterKeywords;

    /** IMAP UIDVALIDITY，变化时自动重置增量游标 */
    private Long uidValidity;

    /** 已扫描到的最大 IMAP UID（无论是否命中过滤均推进，避免重复扫描） */
    private Long lastUid;

    private LocalDateTime lastSyncTime;

    /** SUCCESS / FAIL */
    private String lastSyncStatus;

    private String lastSyncError;
}
