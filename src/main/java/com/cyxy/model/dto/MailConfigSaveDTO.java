package com.cyxy.model.dto;

import lombok.Data;

/**
 * 邮箱配置保存 / 测试连接入参（JSON 字段经 Jackson SNAKE_CASE 自动映射）。
 */
@Data
public class MailConfigSaveDTO {

    private String accountName;

    private String emailAddress;

    /** 客户端授权码明文；编辑已有配置且未修改时允许留空，后端保留原密文 */
    private String authCode;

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
}
