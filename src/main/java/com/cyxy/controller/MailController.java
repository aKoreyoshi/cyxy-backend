package com.cyxy.controller;

import com.cyxy.common.Result;
import com.cyxy.common.UserContext;
import com.cyxy.model.dto.MailIdsDTO;
import com.cyxy.model.dto.MailSyncDTO;
import com.cyxy.model.vo.MailActionVOs;
import com.cyxy.model.vo.MailDetailVO;
import com.cyxy.service.MailService;
import com.cyxy.service.MailSyncService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/**
 * 邮件业务接口（/api/mail/**）。
 * 权限说明：
 * - 个人已读/未读与查看接口不列入 write_api_patterns，只读角色也可管理自己的阅读态。
 * - /api/mail/sync 列入 MAIL_LIST 菜单的 write_api_patterns，由拦截器限制只读角色不能手动触发全库同步。
 */
@RestController
@RequestMapping("/api/mail")
@RequiredArgsConstructor
public class MailController {

    private final MailService mailService;
    private final MailSyncService mailSyncService;

    @GetMapping("/unread-summary")
    public Result<MailActionVOs.UnreadSummaryVO> unreadSummary(
            @RequestParam(defaultValue = "100") int limit) {
        Long userId = UserContext.get().user().getId();
        return Result.ok(mailService.getUnreadSummary(userId, limit));
    }

    @GetMapping("/list")
    public Result<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "ALL") String readStatus,
            @RequestParam(required = false) Boolean hasAttachment) {
        Long userId = UserContext.get().user().getId();
        return Result.ok(mailService.listMails(userId, pageNumber, pageSize, keyword, readStatus, hasAttachment));
    }

    @GetMapping("/detail")
    public Result<MailDetailVO> detail(
            @RequestParam Long id,
            @RequestParam(defaultValue = "true") boolean autoRead) {
        Long userId = UserContext.get().user().getId();
        return Result.ok(mailService.getDetail(userId, id, autoRead));
    }

    @PostMapping("/mark-read")
    public Result<Void> markRead(@RequestBody MailIdsDTO dto) {
        Long userId = UserContext.get().user().getId();
        mailService.markRead(userId, dto == null ? null : dto.getIds());
        return Result.ok();
    }

    @PostMapping("/mark-unread")
    public Result<Void> markUnread(@RequestBody MailIdsDTO dto) {
        Long userId = UserContext.get().user().getId();
        mailService.markUnread(userId, dto == null ? null : dto.getIds());
        return Result.ok();
    }

    @PostMapping("/mark-all-read")
    public Result<Map<String, Integer>> markAllRead() {
        Long userId = UserContext.get().user().getId();
        int count = mailService.markAllRead(userId);
        return Result.ok(Map.of("updated_count", count));
    }

    @PostMapping("/sync")
    public Result<MailActionVOs.SyncResultVO> sync(@RequestBody(required = false) MailSyncDTO dto) {
        boolean resetCursor = dto != null && Boolean.TRUE.equals(dto.getResetCursor());
        return Result.ok(mailSyncService.syncPrimaryManual(resetCursor));
    }

    @GetMapping("/attachment/download")
    public void downloadAttachment(@RequestParam Long id, HttpServletResponse response) throws IOException {
        mailService.downloadAttachment(id, response);
    }
}
