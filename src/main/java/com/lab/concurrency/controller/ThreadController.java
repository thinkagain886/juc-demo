package com.lab.concurrency.controller;

import com.lab.concurrency.model.TestResult;
import com.lab.concurrency.service.thread.ThreadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 线程基础模块 REST 控制器
 * 接口前缀：/api/thread/
 *
 * 每个接口对应一个知识点演示，参数可调节，观察不同效果
 */
@Slf4j
@RestController
@RequestMapping("/api/thread")
@RequiredArgsConstructor
@CrossOrigin
public class ThreadController {

    private final ThreadService threadService;

    /**
     * 线程创建三种方式对比
     * GET /api/thread/create?type=thread|runnable|callable
     */
    @GetMapping("/create")
    public TestResult create(@RequestParam(defaultValue = "runnable") String type) throws Exception {
        log.info("[THREAD] 请求线程创建演示，type={}", type);
        return threadService.createThread(type);
    }

    /**
     * 线程生命周期演示
     * GET /api/thread/lifecycle
     */
    @GetMapping("/lifecycle")
    public TestResult lifecycle() throws InterruptedException {
        log.info("[THREAD] 请求线程生命周期演示");
        return threadService.demonstrateLifecycle();
    }

    /**
     * 线程中断机制演示
     * POST /api/thread/interrupt
     */
    @PostMapping("/interrupt")
    public TestResult interrupt() throws InterruptedException {
        log.info("[THREAD] 请求线程中断演示");
        return threadService.demonstrateInterrupt();
    }

    /**
     * 生产者-消费者（wait/notify）演示
     * POST /api/thread/producer-consumer?producers=2&consumers=3
     */
    @PostMapping("/producer-consumer")
    public TestResult producerConsumer(
            @RequestParam(defaultValue = "2") int producers,
            @RequestParam(defaultValue = "3") int consumers) throws InterruptedException {
        log.info("[THREAD] 请求生产者-消费者演示，producers={}, consumers={}", producers, consumers);
        return threadService.demonstrateProducerConsumer(producers, consumers);
    }

    /**
     * ThreadLocal 演示
     * GET /api/thread/threadlocal
     */
    @GetMapping("/threadlocal")
    public TestResult threadLocal() throws InterruptedException {
        log.info("[THREAD] 请求 ThreadLocal 演示");
        return threadService.demonstrateThreadLocal();
    }
}
