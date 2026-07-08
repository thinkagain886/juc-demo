package com.lab.concurrency.controller;

import com.lab.concurrency.model.TestResult;
import com.lab.concurrency.service.lock.LockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 锁机制模块 REST 控制器
 * 接口前缀：/api/lock/
 */
@Slf4j
@RestController
@RequestMapping("/api/lock")
@RequiredArgsConstructor
@CrossOrigin
public class LockController {

    private final LockService lockService;

    /** synchronized 演示：POST /api/lock/synchronized?type=object&threads=10 */
    @PostMapping("/synchronized")
    public TestResult synchronizedDemo(
            @RequestParam(defaultValue = "object") String type,
            @RequestParam(defaultValue = "10") int threads) throws InterruptedException {
        return lockService.demonstrateSynchronized(type, threads);
    }

    /** volatile 演示：GET /api/lock/volatile?withVolatile=true */
    @GetMapping("/volatile")
    public TestResult volatileDemo(
            @RequestParam(defaultValue = "true") boolean withVolatile) throws InterruptedException {
        return lockService.demonstrateVolatile(withVolatile);
    }

    /** CAS 演示：POST /api/lock/cas?threads=100&operations=10000 */
    @PostMapping("/cas")
    public TestResult cas(
            @RequestParam(defaultValue = "50") int threads,
            @RequestParam(defaultValue = "1000") int operations) throws InterruptedException {
        return lockService.demonstrateCas(threads, operations);
    }

    /** AQS 演示：POST /api/lock/aqs?type=exclusive&threads=5 */
    @PostMapping("/aqs")
    public TestResult aqs(
            @RequestParam(defaultValue = "exclusive") String type,
            @RequestParam(defaultValue = "5") int threads) throws InterruptedException {
        return lockService.demonstrateAqs(type, threads);
    }

    /** ReentrantLock 演示：POST /api/lock/reentrant?mode=fair */
    @PostMapping("/reentrant")
    public TestResult reentrant(
            @RequestParam(defaultValue = "fair") String mode) throws Exception {
        return lockService.demonstrateReentrantLock(mode);
    }

    /** 读写锁演示：POST /api/lock/readwrite?readers=8&writers=2 */
    @PostMapping("/readwrite")
    public TestResult readWrite(
            @RequestParam(defaultValue = "8") int readers,
            @RequestParam(defaultValue = "2") int writers) throws InterruptedException {
        return lockService.demonstrateReadWriteLock(readers, writers);
    }

    /** StampedLock 演示：POST /api/lock/stamped?readers=10&writers=2 */
    @PostMapping("/stamped")
    public TestResult stamped(
            @RequestParam(defaultValue = "10") int readers,
            @RequestParam(defaultValue = "2") int writers) throws InterruptedException {
        return lockService.demonstrateStampedLock(readers, writers);
    }

    /** 死锁演示：POST /api/lock/deadlock?detect=true */
    @PostMapping("/deadlock")
    public TestResult deadlock(
            @RequestParam(defaultValue = "true") boolean detect) throws InterruptedException {
        return lockService.demonstrateDeadlock(detect);
    }

    /** 锁性能基准：POST /api/lock/benchmark?threads=50&operations=10000 */
    @PostMapping("/benchmark")
    public TestResult benchmark(
            @RequestParam(defaultValue = "20") int threads,
            @RequestParam(defaultValue = "10000") int operations) throws InterruptedException {
        return lockService.lockBenchmark(threads, operations);
    }
}
