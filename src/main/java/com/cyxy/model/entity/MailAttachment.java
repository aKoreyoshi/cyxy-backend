package com.cyxy.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 邮件附件元信息表（mail_attachment）。
 * 同步邮件时只记录元信息与 part_index，不下载附件内容；用户点击下载时实时按需从 163 拉取。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mail_attachment")
public class MailAttachment extends BaseEntity {

    private Long mailId;

    /** 附件在 MIME 树中的扁平序号（从 0 开始，与解析阶段严格一致） */
    private Integer partIndex;

    private String fileName;

    private String contentType;

    private Long fileSize;
}
