package com.lab.concurrency.controller;

import com.lab.concurrency.model.TestResult;
import com.lab.concurrency.service.container.ContainerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 并发容器模块 REST 控制器
 * 接口前缀：/api/container/
 */
@Slf4j
@RestController
@RequestMapping("/api/container")
@RequiredArgsConstructor
@CrossOrigin
public class ContainerController {

    private final ContainerService containerService;

    /** ConcurrentHashMap：POST /api/container/concurrent-hashmap?threads=20&operations=1000 */
    @PostMapping("/concurrent-hashmap")
    public TestResult concurrentHashMap(
            @RequestParam(defaultValue = "20") int threads,
            @RequestParam(defaultValue = "500") int operations) throws InterruptedException {
        return containerService.demonstrateConcurrentHashMap(threads, operations);
    }

    /** CopyOnWriteArrayList：POST /api/container/cow-list?readers=10&writers=2 */
    @PostMapping("/cow-list")
    public TestResult cowList(
            @RequestParam(defaultValue = "10") int readers,
            @RequestParam(defaultValue = "2") int writers) throws InterruptedException {
        return containerService.demonstrateCowList(readers, writers);
    }

    /** 阻塞队列：POST /api/container/blocking-queue?type=array */
    @PostMapping("/blocking-queue")
    public TestResult blockingQueue(
            @RequestParam(defaultValue = "array") String type) throws InterruptedException {
        return containerService.demonstrateBlockingQueue(type);
    }

    /** 安全集合对比：POST /api/container/safety-test?threads=20&operations=500 */
    @PostMapping("/safety-test")
    public TestResult safetyTest(
            @RequestParam(defaultValue = "20") int threads,
            @RequestParam(defaultValue = "500") int operations) throws InterruptedException {
        return containerService.demonstrateSafetyTest(threads, operations);
    }
}
