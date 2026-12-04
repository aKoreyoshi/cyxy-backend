package com.cyxy.controller;

import com.cyxy.common.Result;
import com.cyxy.model.dto.MailConfigSaveDTO;
import com.cyxy.model.vo.MailActionVOs;
import com.cyxy.model.vo.MailConfigVO;
import com.cyxy.service.MailConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 邮箱配置管理接口（/api/system/mail-config/**）。
 * 自动受 AuthInterceptor 对 /api/system/** 的超级管理员拦截保护，普通角色调用直接 403。
 */
@RestController
@RequestMapping("/api/system/mail-config")
@RequiredArgsConstructor
public class SysMailConfigController {

    private final MailConfigService mailConfigService;

    @GetMapping("/current")
    public Result<MailConfigVO> current() {
        return Result.ok(mailConfigService.getCurrentConfig());
    }

    @PostMapping("/save")
    public Result<MailConfigVO> save(@RequestBody MailConfigSaveDTO dto) {
        return Result.ok(mailConfigService.saveConfig(dto));
    }

    @PostMapping("/test")
    public Result<MailActionVOs.TestResultVO> test(@RequestBody(required = false) MailConfigSaveDTO dto) {
        return Result.ok(mailConfigService.testConnection(dto));
    }
}
