package com.lab.concurrency.controller;

import com.lab.concurrency.model.TestResult;
import com.lab.concurrency.service.pool.PoolService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 线程池模块 REST 控制器
 * 接口前缀：/api/pool/
 */
@Slf4j
@RestController
@RequestMapping("/api/pool")
@RequiredArgsConstructor
@CrossOrigin
public class PoolController {

    private final PoolService poolService;

    /** execute/submit/Callable/Future 对比：POST /api/pool/submit */
    @PostMapping("/submit")
    public TestResult submit() throws Exception {
        log.info("[THREAD_POOL] 请求 execute/submit/Future 演示");
        return poolService.demonstrateSubmit();
    }

    /** 内置线程池对比：POST /api/pool/builtin?type=fixed&tasks=20&delay=100 */
    @PostMapping("/builtin")
    public TestResult builtin(
            @RequestParam(defaultValue = "fixed") String type,
            @RequestParam(defaultValue = "20") int tasks,
            @RequestParam(defaultValue = "100") int delay) throws InterruptedException {
        log.info("[THREAD_POOL] 请求内置线程池演示，type={}, tasks={}", type, tasks);
        return poolService.demonstrateBuiltinPool(type, tasks, delay);
    }

    /** 自定义线程池：POST /api/pool/custom（JSON Body） */
    @PostMapping("/custom")
    public TestResult custom(@RequestBody CustomPoolRequest req) throws InterruptedException {
        log.info("[THREAD_POOL] 请求自定义线程池，{}", req);
        return poolService.demonstrateCustomPool(
                req.getCoreSize(), req.getMaxSize(), req.getQueueSize(),
                req.getRejectPolicy(), req.getTaskCount());
    }

    /** CompletableFuture：POST /api/pool/completable-future?scenario=chain */
    @PostMapping("/completable-future")
    public TestResult completableFuture(
            @RequestParam(defaultValue = "chain") String scenario) throws Exception {
        log.info("[THREAD_POOL] 请求 CompletableFuture 演示，scenario={}", scenario);
        return poolService.demonstrateCompletableFuture(scenario);
    }

    /** ForkJoin：POST /api/pool/forkjoin?arraySize=1000000 */
    @PostMapping("/forkjoin")
    public TestResult forkjoin(
            @RequestParam(defaultValue = "1000000") int arraySize) throws Exception {
        log.info("[THREAD_POOL] 请求 ForkJoin 演示，arraySize={}", arraySize);
        return poolService.demonstrateForkJoin(arraySize);
    }

    /** 压测：POST /api/pool/stress-test（JSON Body） */
    @PostMapping("/stress-test")
    public TestResult stressTest(@RequestBody StressTestRequest req) throws InterruptedException {
        log.info("[THREAD_POOL] 请求压测，taskCount={}, taskDuration={}", req.getTaskCount(), req.getTaskDuration());
        return poolService.stressTest(req.getTaskCount(), req.getTaskDuration());
    }

    /** 自定义线程池请求体 */
    @Data
    public static class CustomPoolRequest {
        private int coreSize = 5;
        private int maxSize = 10;
        private int queueSize = 20;
        private String rejectPolicy = "AbortPolicy";
        private int taskCount = 50;
    }

    /** 压测请求体 */
    @Data
    public static class StressTestRequest {
        private int taskCount = 1000;
        private int taskDuration = 50;
    }
}
