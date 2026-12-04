package com.cyxy.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.cyxy.model.entity.MailUserRead;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface MailUserReadMapper extends BaseMapper<MailUserRead> {

    /**
     * 幂等标记已读：联合主键 (mail_id, user_id) 已存在时自动忽略，避免并发重复点击报错。
     */
    @Insert("INSERT IGNORE INTO mail_user_read (mail_id, user_id, read_time) VALUES (#{mailId}, #{userId}, #{readTime})")
    int insertIgnore(@Param("mailId") Long mailId,
                     @Param("userId") Long userId,
                     @Param("readTime") LocalDateTime readTime);

    /**
     * 查当前用户在给定邮件集合中已读的 mail_id 列表（用于列表页批量拼装 is_read，避免 N+1 查询）。
     */
    @Select({
            "<script>",
            "SELECT mail_id FROM mail_user_read",
            "WHERE user_id = #{userId} AND mail_id IN",
            "<foreach collection='mailIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "</script>"
    })
    List<Long> selectReadMailIds(@Param("userId") Long userId, @Param("mailIds") List<Long> mailIds);
}
