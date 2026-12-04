package com.cyxy.model.dto;

import lombok.Data;

/**
 * 手动同步入参；reset_cursor=true 时归零 last_uid 按回溯天数重扫（用于修改过滤规则后补拉）。
 */
@Data
public class MailSyncDTO {

    private Boolean resetCursor;
}
