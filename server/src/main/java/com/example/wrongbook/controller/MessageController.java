package com.example.wrongbook.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.wrongbook.common.RestResponse;
import com.example.wrongbook.entity.Message;
import com.example.wrongbook.service.MessageService;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.hibernate.validator.constraints.Range;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/message")
@RequiredArgsConstructor
public class MessageController {

    private final MessageService messageService;

    @GetMapping("/page")
    public RestResponse<Page<Message>> page(@RequestParam(defaultValue = "1") @Min(value = 1, message = "页码至少为 1") Integer pageNum,
                                            @RequestParam(defaultValue = "10") @Range(min = 1, max = 100, message = "每页条数须为 1-100") Integer pageSize,
                                            @RequestParam(required = false) @Range(min = 0, max = 1, message = "已读状态只能为 0 或 1") Integer isRead) {
        return RestResponse.ok(messageService.page(pageNum, pageSize, isRead));
    }

    @PutMapping("/{id}/read")
    public RestResponse<Void> markRead(@PathVariable Long id) {
        messageService.markRead(id);
        return RestResponse.ok();
    }

    @GetMapping("/unread-count")
    public RestResponse<Long> unreadCount() {
        return RestResponse.ok(messageService.unreadCount());
    }
}
