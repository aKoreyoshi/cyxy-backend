package com.cyxy.model.dto;

import lombok.Data;

import java.util.List;

/**
 * 批量标记已读 / 未读入参。
 */
@Data
public class MailIdsDTO {

    private List<Long> ids;
}
