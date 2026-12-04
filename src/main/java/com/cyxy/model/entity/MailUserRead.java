package com.cyxy.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户独立邮件已读状态表（mail_user_read）。
 * 不继承 BaseEntity：无 is_deleted 列，采用联合主键 (mail_id, user_id) 物理增删。
 * 有记录 = 当前用户已读；无记录 = 当前用户未读。
 */
@Data
@TableName("mail_user_read")
public class MailUserRead {

    private Long mailId;

    private Long userId;

    private LocalDateTime readTime;
}
