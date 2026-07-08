package com.lab.concurrency.controller;

import com.lab.concurrency.model.TestResult;
import com.lab.concurrency.service.sync.SyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 并发工具类模块 REST 控制器
 * 接口前缀：/api/sync/
 */
@Slf4j
@RestController
@RequestMapping("/api/sync")
@RequiredArgsConstructor
@CrossOrigin
public class SyncController {

    private final SyncService syncService;

    /** CountDownLatch：POST /api/sync/countdown?parties=5 */
    @PostMapping("/countdown")
    public TestResult countdown(@RequestParam(defaultValue = "5") int parties) throws InterruptedException {
        return syncService.demonstrateCountDownLatch(parties);
    }

    /** CyclicBarrier：POST /api/sync/barrier?parties=5&rounds=3 */
    @PostMapping("/barrier")
    public TestResult barrier(
            @RequestParam(defaultValue = "5") int parties,
            @RequestParam(defaultValue = "3") int rounds) throws InterruptedException {
        return syncService.demonstrateCyclicBarrier(parties, rounds);
    }

    /** Semaphore：POST /api/sync/semaphore?permits=3&threads=10 */
    @PostMapping("/semaphore")
    public TestResult semaphore(
            @RequestParam(defaultValue = "3") int permits,
            @RequestParam(defaultValue = "10") int threads) throws InterruptedException {
        return syncService.demonstrateSemaphore(permits, threads);
    }

    /** Exchanger：POST /api/sync/exchanger */
    @PostMapping("/exchanger")
    public TestResult exchanger() throws InterruptedException {
        return syncService.demonstrateExchanger();
    }

    /** Phaser：POST /api/sync/phaser?phases=3&parties=4 */
    @PostMapping("/phaser")
    public TestResult phaser(
            @RequestParam(defaultValue = "3") int phases,
            @RequestParam(defaultValue = "4") int parties) throws InterruptedException {
        return syncService.demonstratePhaser(phases, parties);
    }
}
