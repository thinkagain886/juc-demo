package com.lab.concurrency.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSE 日志广播中心 — LogEventBus
 *
 * 学习目标：了解 Server-Sent Events (SSE) 的工作原理
 *
 * 原理：
 *   - 客户端通过 EventSource API 建立一个长连接到 /api/logs/stream
 *   - 服务端持有 SseEmitter 对象，可以随时向客户端推送数据
 *   - 这是"服务端推送"模式，不需要客户端轮询，实时性好
 *   - 与 WebSocket 的区别：SSE 是单向的（服务端→客户端），WebSocket 是双向的
 *
 * [Why] 使用 ConcurrentHashMap 而不是 HashMap：
 *   - 多个测试线程可能同时调用 publish()，HashMap 非线程安全会抛异常
 *   - ConcurrentHashMap 分段锁机制，高并发下安全且性能好
 */
@Slf4j       // [What] Lombok 自动注入 SLF4J Logger，等价于 private static final Logger log = ...
@Component   // [What] 注册为 Spring Bean，可以在任意 Service 中通过 @Autowired 注入
public class LogEventBus {

    /** 时间戳格式：HH:mm:ss.SSS（毫秒级），用于日志前缀 */
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /**
     * SSE 连接注册表
     * Key：客户端唯一 ID（UUID）
     * Value：SseEmitter 对象（持有与该客户端的连接）
     *
     * [Why] ConcurrentHashMap：多线程并发 publish() 时安全迭代
     */
    private final Map<String, SseEmitter> emitters = new ConcurrentHashMap<>();

    /**
     * 注册新的 SSE 连接
     * 当前端 EventSource 建立连接时调用此方法
     *
     * @return 新建的 SseEmitter，Spring MVC 会将其绑定到该 HTTP 响应
     */
    public SseEmitter register() {
        // [What] 为每个连接分配唯一 ID，便于后续清理
        String id = UUID.randomUUID().toString();

        // [What] 超时时间设为 30 分钟（毫秒），超时后自动断开并触发 onTimeout 回调
        // [Why] 不能设为 -1（永不超时），否则线程资源无法释放
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);

        // [What] 注册到 Map，后续 publish() 时遍历所有 emitter 广播
        emitters.put(id, emitter);

        // [What] 连接超时时，从 Map 中移除，释放内存
        emitter.onTimeout(() -> {
            emitters.remove(id);
            log.debug("[SSE] 客户端连接超时，已移除 id={}", id);
        });

        // [What] 连接完成（正常关闭）时移除
        emitter.onCompletion(() -> {
            emitters.remove(id);
            log.debug("[SSE] 客户端连接关闭，已移除 id={}", id);
        });

        // [What] 发生错误时移除（如客户端刷新页面导致连接断开）
        emitter.onError(e -> {
            emitters.remove(id);
            log.debug("[SSE] 客户端连接异常，已移除 id={}, error={}", id, e.getMessage());
        });

        log.info("[SSE] 新客户端连接，id={}，当前连接数={}", id, emitters.size());
        return emitter;
    }

    /**
     * 广播日志消息到所有已连接的前端客户端
     *
     * @param type    日志类型：INFO/WARN/ERROR/PRINCIPLE
     * @param message 消息内容（应包含模块前缀，如 "[LOCK][Thread-1] 获取锁成功"）
     *
     * [Why] synchronized 迭代 + 删除失效 emitter：
     *   避免在迭代过程中某个 emitter 异常导致 ConcurrentModificationException
     */
    public void publish(String type, String message) {
        // [What] 构建带时间戳的完整日志行
        String timestamp = LocalTime.now().format(TIME_FMT);
        String logLine = String.format("[%s] [%s] %s", timestamp, type, message);

        // [What] 同时输出到控制台（Logback），便于开发时查看
        log.debug("SSE推送 → {}", logLine);

        // [What] 收集需要删除的失效 emitter（连接已断开的客户端）
        List<String> deadIds = new ArrayList<>();

        // [What] 遍历所有连接的客户端，逐一推送
        emitters.forEach((id, emitter) -> {
            try {
                // [What] SseEmitter.event() 构建 SSE 事件
                // data(logLine) 是事件的数据内容，前端 event.data 接收
                // name(type) 是事件名称，前端可用 addEventListener(type, ...) 监听特定类型
                emitter.send(SseEmitter.event()
                        .name(type)        // 事件类型（前端按类型着色）
                        .data(logLine));   // 事件数据（日志内容）
            } catch (IOException e) {
                // [What] 推送失败通常意味着客户端已断开（如关闭标签页）
                // [Why] 不抛出异常，而是标记为待删除，避免影响其他客户端
                deadIds.add(id);
                log.debug("[SSE] 推送失败，标记删除 id={}", id);
            }
        });

        // [What] 批量删除失效连接，避免内存泄漏
        deadIds.forEach(emitters::remove);
    }

    /**
     * 便捷方法：发布 INFO 类型日志（蓝色，正常执行步骤）
     */
    public void info(String message) {
        publish("INFO", message);
    }

    /**
     * 便捷方法：发布 WARN 类型日志（黄色，竞争或等待）
     */
    public void warn(String message) {
        publish("WARN", message);
    }

    /**
     * 便捷方法：发布 ERROR 类型日志（红色，问题现象）
     */
    public void error(String message) {
        publish("ERROR", message);
    }

    /**
     * 便捷方法：发布 PRINCIPLE 类型日志（绿色，原理旁白）
     * [Why] PRINCIPLE 类型专门用于解释"刚才现象背后的原理"，是学习型日志的核心
     */
    public void principle(String message) {
        publish("PRINCIPLE", message);
    }

    /**
     * 获取当前在线的 SSE 连接数（用于调试）
     */
    public int getConnectionCount() {
        return emitters.size(); // [What] 返回当前注册的 emitter 数量
    }
}
