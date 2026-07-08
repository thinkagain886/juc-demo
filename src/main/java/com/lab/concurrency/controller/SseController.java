package com.lab.concurrency.controller;

import com.lab.concurrency.infrastructure.LogEventBus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * SSE 日志流控制器
 *
 * 学习目标：理解 Server-Sent Events 如何在 Spring MVC 中实现
 *
 * SSE 工作流程：
 *   前端 new EventSource('/api/logs/stream')
 *       ↓ HTTP GET 请求
 *   服务端返回 Content-Type: text/event-stream（长连接不关闭）
 *       ↓ 保持连接
 *   服务端随时通过 SseEmitter.send() 推送数据
 *       ↓ 推送数据
 *   前端 EventSource.onmessage 或 addEventListener 接收
 */
@Slf4j
@RestController
@RequestMapping("/api/logs")
@RequiredArgsConstructor // [What] Lombok 生成包含所有 final 字段的构造器，实现构造器注入
@CrossOrigin             // [What] 允许跨域，方便前端开发调试
public class SseController {

    /** SSE 广播中心，注入后可向所有客户端推送日志 */
    private final LogEventBus logEventBus;

    /**
     * SSE 日志流端点
     *
     * 关键配置：produces = MediaType.TEXT_EVENT_STREAM_VALUE
     * [Why] 必须声明 Content-Type 为 text/event-stream，浏览器才会识别为 SSE 协议
     *       否则浏览器会把响应当作普通文本处理，EventSource 无法正常工作
     *
     * @return SseEmitter：Spring MVC 特殊返回类型，保持 HTTP 连接不关闭
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamLogs() {
        log.info("[SSE] 新的日志流连接请求，当前连接数={}", logEventBus.getConnectionCount());

        // [What] 在 LogEventBus 中注册此连接，返回 SseEmitter
        // [Why] Spring MVC 会将 SseEmitter 与当前 HTTP 响应绑定，保持连接
        SseEmitter emitter = logEventBus.register();

        // [What] 连接建立后立即发送一条欢迎消息，验证 SSE 通道是否正常
        logEventBus.info("🟢 SSE 日志通道已建立，等待测试执行...");

        return emitter;
    }
}
