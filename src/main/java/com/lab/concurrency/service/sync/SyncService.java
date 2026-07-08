package com.lab.concurrency.service.sync;

import com.lab.concurrency.infrastructure.LogEventBus;
import com.lab.concurrency.model.TestResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 并发工具类演示 Service
 *
 * 学习目标：掌握 JUC 提供的高级同步协调工具，理解各自的应用场景
 *
 * 模块前缀：[SYNC]
 *
 * 工具类对比：
 *   CountDownLatch  → 一次性倒计时，主线程等所有子线程完成
 *   CyclicBarrier   → 可重用屏障，所有线程到达同一个点再一起继续
 *   Semaphore       → 信号量，控制同时访问的线程数（限流）
 *   Exchanger       → 两线程交换数据
 *   Phaser          → 多阶段屏障，灵活的分代同步
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncService {

    private final LogEventBus logBus;

    // ==================== 1. CountDownLatch ====================

    /**
     * 【演示】CountDownLatch：倒计时门闩
     *
     * 痛点：主线程如何等待所有子线程完成，再汇总结果？（用join太复杂）
     *
     * 场景：
     *   - 主线程等所有子线程初始化完成
     *   - 并发测试：让所有线程同时起跑（控制发令枪）
     *   - 聚合多个异步任务的结果
     *
     * 原理：AQS 共享模式，state=parties
     *   countDown()：state-1
     *   await()：state==0 时放行，否则阻塞
     *
     * ⚠️ 一次性：CountDownLatch 用完不能重置，重复使用用 CyclicBarrier
     *
     * @param parties 参与线程数
     */
    public TestResult demonstrateCountDownLatch(int parties) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[SYNC] ========== CountDownLatch 演示，parties=" + parties + " ==========");

        // [What] 场景1：主线程等所有子线程完成
        CountDownLatch latch = new CountDownLatch(parties); // [What] 初始计数=parties
        List<Long> taskTimes = Collections.synchronizedList(new ArrayList<>());

        logBus.info("[SYNC] 主线程启动 " + parties + " 个子线程，然后 await() 等待所有完成...");

        for (int i = 0; i < parties; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                long taskStart = System.currentTimeMillis();
                // [What] 模拟不同耗时的任务
                try {
                    Thread.sleep(100 + (long)(Math.random() * 200));
                    logBus.info("[SYNC] 线程-" + tid + " 完成任务，调用 countDown()，剩余=" + (latch.getCount() - 1));
                    taskTimes.add(System.currentTimeMillis() - taskStart);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    latch.countDown(); // [What] 计数-1，当计数到0时唤醒所有等待的线程
                }
            }, "任务线程-" + tid).start();
        }

        logBus.warn("[SYNC] 主线程调用 await()，阻塞等待计数归零...");
        boolean done = latch.await(10, TimeUnit.SECONDS); // [What] 等到计数=0或超时
        logBus.info("[SYNC] 主线程被唤醒！all done=" + done + "，耗时=" + (System.currentTimeMillis() - startTime) + "ms");

        // [What] 场景2：发令枪（所有线程同时起跑）
        logBus.info("[SYNC] 场景2：发令枪，让所有线程同时开始");
        CountDownLatch startGun = new CountDownLatch(1); // [What] 发令枪，只需倒计1次
        CountDownLatch finishLine = new CountDownLatch(parties);

        for (int i = 0; i < parties; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    startGun.await(); // [What] 所有线程在这里等待，等发令枪
                    logBus.info("[SYNC] 线程-" + tid + " 起跑！");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    finishLine.countDown();
                }
            }).start();
        }
        Thread.sleep(100);
        logBus.warn("[SYNC] 发令枪！countDown()，所有等待线程同时出发");
        startGun.countDown(); // [What] 发令枪触发，所有等待线程同时醒来
        finishLine.await(5, TimeUnit.SECONDS);

        logBus.principle("[SYNC][原理] CountDownLatch 基于 AQS 共享模式：\n" +
                "  await() → 检查 state==0？否则 park 挂起\n" +
                "  countDown() → state-1，若 state==0，unpark 所有等待线程");
        logs.add("CountDownLatch演示完成");

        return TestResult.builder()
                .testName("CountDownLatch 演示")
                .success(done)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(parties)
                .metrics(Map.of("parties", parties, "allDone", done))
                .logs(logs)
                .principle("CountDownLatch：一次性倒计时\nCountDownLatch(N)：初始计数N\ncountDown()：计数-1\nawait()：等待计数归0\n\n两种用法：\n1.主线程等子线程完成\n2.发令枪让所有线程同时起跑")
                .conclusion("⚠️ CountDownLatch 不可重置！用完即废，需要重复用 CyclicBarrier\n" +
                        "⚠️ countDown() 可以在多个线程中调用，也可以同一线程调用多次\n" +
                        "✅ 等待多个异步操作完成：配合 CompletableFuture.allOf 更优雅")
                .build();
    }

    // ==================== 2. CyclicBarrier ====================

    /**
     * 【演示】CyclicBarrier：循环屏障
     *
     * 痛点：多个线程到达某个同步点后，才能一起继续下一阶段（且可重复）
     *
     * 与 CountDownLatch 的区别：
     *   CountDownLatch：一次性，主线程等子线程
     *   CyclicBarrier：可重用，所有参与线程互等（到齐了一起走）
     *
     * 场景：
     *   - 分阶段计算：每轮计算完毕后汇总，再进行下一轮
     *   - 并行测试：确保所有线程在同一时刻开始每个测试阶段
     *
     * @param parties 参与线程数
     * @param rounds  重复轮次（体现"Cyclic"可重用特性）
     */
    public TestResult demonstrateCyclicBarrier(int parties, int rounds) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[SYNC] ========== CyclicBarrier 演示，parties=" + parties + "，rounds=" + rounds + " ==========");

        // [What] barrierAction：当所有线程都到达屏障时，由最后一个到达的线程执行
        CyclicBarrier barrier = new CyclicBarrier(parties, () -> {
            // [What] 此代码在所有线程 await() 完成后、继续之前执行（由最后到达的线程执行）
            logBus.warn("[SYNC] 所有线程已到达屏障！执行屏障动作（汇总本轮结果）...");
        });

        CountDownLatch allDone = new CountDownLatch(parties);

        for (int i = 0; i < parties; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    for (int round = 1; round <= rounds; round++) {
                        // [What] 模拟本阶段工作
                        Thread.sleep(50 + (long)(Math.random() * 100));
                        logBus.info("[SYNC] 线程-" + tid + " 完成第" + round + "轮，到达屏障等待其他线程...");

                        barrier.await(); // [What] 等待所有线程都到达屏障
                        // [What] 所有线程通过屏障后，barrier 自动重置，可以继续下一轮
                        logBus.info("[SYNC] 线程-" + tid + " 通过屏障，开始第" + (round + 1) + "轮");
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    allDone.countDown();
                }
            }, "屏障线程-" + tid).start();
        }

        allDone.await(30, TimeUnit.SECONDS);
        logBus.principle("[SYNC][原理] CyclicBarrier 内部用 ReentrantLock + Condition 实现：\n" +
                "  await() → count-1，若 count>0 则 Condition.await() 等待\n" +
                "  最后一个到达：count=0，执行 barrierAction，然后 Condition.signalAll()\n" +
                "  重置：generation 换代，count 恢复为 parties，可以开始下一轮");
        logs.add("CyclicBarrier演示完成");

        return TestResult.builder()
                .testName("CyclicBarrier 演示")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(parties)
                .metrics(Map.of("parties", parties, "rounds", rounds))
                .logs(logs)
                .principle("CyclicBarrier：可重用屏障\n所有参与线程互相等待，到齐了一起通过\nauto-reset 后可以下一轮继续使用\nbarrierAction：所有线程到齐时自动执行")
                .conclusion("⚠️ 若某个线程被中断，其他等待线程会收到 BrokenBarrierException\n" +
                        "⚠️ await() 超时也会触发 BrokenBarrierException\n" +
                        "✅ 与 CountDownLatch 的核心区别：CyclicBarrier 可重用，参与者互等")
                .build();
    }

    // ==================== 3. Semaphore ====================

    /**
     * 【演示】Semaphore：信号量，限制并发访问数
     *
     * 痛点：数据库连接池只有10个连接，100个线程同时来怎么限流？
     *
     * 原理：AQS 共享模式，state=permits（许可证数量）
     *   acquire()：state-1，<0则等待
     *   release()：state+1，唤醒等待线程
     *
     * 场景：
     *   - 数据库连接池限流
     *   - 限制某个接口的并发调用数
     *   - 停车场模型（N个车位）
     *
     * @param permits 许可证数量（最大并发数）
     * @param threads 总线程数（大于permits，演示等待效果）
     */
    public TestResult demonstrateSemaphore(int permits, int threads) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[SYNC] ========== Semaphore 演示，许可=" + permits + "，线程=" + threads + " ==========");

        Semaphore semaphore = new Semaphore(permits, true); // [What] 公平模式，按等待顺序获取
        AtomicInteger currentConcurrent = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    logBus.info("[SYNC] 线程-" + tid + " 请求许可（剩余=" + semaphore.availablePermits() + "）");
                    semaphore.acquire(); // [What] 获取1个许可，若没有则阻塞等待
                    // [What] 获取许可后进入受保护的资源
                    int c = currentConcurrent.incrementAndGet();
                    maxConcurrent.updateAndGet(m -> Math.max(m, c));
                    logBus.warn("[SYNC] 线程-" + tid + " 获得许可，当前并发=" + c + "（最大" + permits + "）");
                    Thread.sleep(100); // [What] 模拟使用资源
                    currentConcurrent.decrementAndGet();
                    logBus.info("[SYNC] 线程-" + tid + " 释放许可");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    semaphore.release(); // [What] 释放许可，唤醒等待队列中的线程
                    latch.countDown();
                }
            }, "Semaphore线程-" + tid).start();
        }

        latch.await(30, TimeUnit.SECONDS);
        logBus.info("[SYNC] 最大实际并发数=" + maxConcurrent.get() + "（不超过permits=" + permits + "）");
        boolean correct = maxConcurrent.get() <= permits;
        logBus.principle("[SYNC][原理] Semaphore 基于 AQS 共享模式：\n" +
                "  state = permits（许可证数量）\n" +
                "  acquire()：tryAcquireShared，state-1，<0则排队\n" +
                "  release()：tryReleaseShared，state+1，唤醒等待者");
        logs.add("Semaphore演示完成");

        return TestResult.builder()
                .testName("Semaphore 限流演示")
                .success(correct)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of("permits", permits, "threads", threads, "maxConcurrent", maxConcurrent.get()))
                .logs(logs)
                .principle("Semaphore：信号量，控制并发访问数量\npermits=N：最多N个线程同时持有\nacquire()：获取许可（没有则等）\nrelease()：释放许可\n\n场景：数据库连接池、API限流、停车场")
                .conclusion("⚠️ acquire() 和 release() 要配对！否则许可泄漏（越来越少）或超发\n" +
                        "⚠️ 公平模式：等待顺序获取；非公平模式：允许插队（默认），吞吐更高\n" +
                        "✅ 与 synchronized 不同：Semaphore 可以在不同线程间 acquire/release")
                .build();
    }

    // ==================== 4. Exchanger ====================

    /**
     * 【演示】Exchanger：两线程交换数据
     *
     * 痛点：两个线程之间如何传递/交换数据？
     *
     * 原理：两个线程都调用 exchange()，双方都到达时交换数据，先到的等待后到的
     *
     * 场景：
     *   - 遗传算法：两个种群交换基因
     *   - 流水线：生产者和消费者交换缓冲区（双缓冲）
     *   - 校对：两个线程各自完成一份工作后交叉校验
     */
    public TestResult demonstrateExchanger() throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[SYNC] ========== Exchanger 演示：两线程数据交换 ==========");

        // [What] Exchanger 只能用于两个线程交换，超过两个线程时结果不确定
        Exchanger<String> exchanger = new Exchanger<>();
        CountDownLatch latch = new CountDownLatch(2);
        List<String> exchangeResults = Collections.synchronizedList(new ArrayList<>());

        // 线程A
        new Thread(() -> {
            try {
                String myData = "线程A的数据（买方报价：100元）";
                logBus.info("[SYNC] 线程A 准备交换，我的数据：" + myData);
                // [What] exchange() 阻塞，等待另一个线程也调用 exchange()，然后互换数据
                String received = exchanger.exchange(myData);
                logBus.info("[SYNC] 线程A 收到线程B的数据：" + received);
                exchangeResults.add("A收到: " + received);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                latch.countDown();
            }
        }, "交换线程A").start();

        Thread.sleep(200); // [What] 让A先到达，演示"等待"效果

        // 线程B
        new Thread(() -> {
            try {
                String myData = "线程B的数据（卖方报价：90元）";
                logBus.warn("[SYNC] 线程B 到达交换点，线程A 一直在等我，现在交换");
                String received = exchanger.exchange(myData); // [What] B到达后，双方立即交换
                logBus.info("[SYNC] 线程B 收到线程A的数据：" + received);
                exchangeResults.add("B收到: " + received);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                latch.countDown();
            }
        }, "交换线程B").start();

        latch.await(10, TimeUnit.SECONDS);
        logBus.info("[SYNC] 交换结果：" + exchangeResults);
        logBus.principle("[SYNC][原理] Exchanger 内部槽（slot）机制：\n" +
                "  第一个到达：把数据放入 slot，park 等待\n" +
                "  第二个到达：取出 slot 中的数据，放入自己的数据，unpark 第一个线程");
        logs.add("Exchanger演示完成");

        return TestResult.builder()
                .testName("Exchanger 数据交换演示")
                .success(exchangeResults.size() == 2)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(2)
                .metrics(Map.of("results", String.join(" | ", exchangeResults)))
                .logs(logs)
                .principle("Exchanger：专为两线程数据交换设计\nexchange(data)：阻塞等待对方，双方都到达时互换\n先到的等待后到的，同步交换")
                .conclusion("⚠️ Exchanger 只适用于两个线程！多个线程使用结果不可预期\n" +
                        "⚠️ exchange() 会阻塞，如果对方永远不来，会死锁，用 exchange(data, timeout, unit)\n" +
                        "✅ 双缓冲场景：生产者写满一个缓冲区后与消费者交换，生产消费互不阻塞")
                .build();
    }

    // ==================== 5. Phaser ====================

    /**
     * 【演示】Phaser：多阶段屏障（CountDownLatch + CyclicBarrier 的增强版）
     *
     * 痛点：
     *   - CountDownLatch 一次性，不能重用
     *   - CyclicBarrier 参与者数固定，不能中途加入/退出
     *
     * Phaser 特点：
     *   - 参与者可以动态注册/注销
     *   - 可以控制每个阶段结束时的行为（onAdvance）
     *   - 支持层级结构（多个 Phaser 组成树）
     *
     * @param phases  阶段数
     * @param parties 参与线程数
     */
    public TestResult demonstratePhaser(int phases, int parties) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[SYNC] ========== Phaser 演示，阶段=" + phases + "，参与者=" + parties + " ==========");

        // [What] 创建 Phaser，注册 parties 个参与者
        // onAdvance 返回 false：继续下一阶段；返回 true：Phaser 终止
        Phaser phaser = new Phaser(parties) {
            @Override
            protected boolean onAdvance(int phase, int registeredParties) {
                // [What] 每个阶段结束时调用，由最后到达的线程在 advance 前调用
                logBus.warn("[SYNC] ===== 阶段 " + phase + " 完成！所有 " + registeredParties + " 个参与者已就绪 =====");
                return phase >= phases - 1; // [What] 达到目标阶段数后终止
            }
        };

        CountDownLatch latch = new CountDownLatch(parties);

        for (int i = 0; i < parties; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    // [What] 每个线程依次完成每个阶段
                    while (!phaser.isTerminated()) { // [What] Phaser 未终止则继续
                        int phase = phaser.getPhase(); // [What] 获取当前阶段编号
                        Thread.sleep(50 + (long)(Math.random() * 100)); // [What] 模拟阶段工作
                        logBus.info("[SYNC] 线程-" + tid + " 完成第" + phase + "阶段任务，等待其他参与者...");
                        phaser.arriveAndAwaitAdvance(); // [What] 到达并等待本阶段所有参与者完成
                        if (!phaser.isTerminated()) {
                            logBus.info("[SYNC] 线程-" + tid + " 进入第" + phaser.getPhase() + "阶段");
                        }
                    }
                    logBus.info("[SYNC] 线程-" + tid + " 所有阶段完成，退出");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    latch.countDown();
                }
            }, "Phaser线程-" + tid).start();
        }

        latch.await(30, TimeUnit.SECONDS);
        logBus.principle("[SYNC][原理] Phaser 内部 state 编码（64位 long）：\n" +
                "  高32位=phase，低32位=参与者计数\n" +
                "  arrive() 减少未到达计数，全到达则 advance()，phase+1");
        logs.add("Phaser演示完成");

        return TestResult.builder()
                .testName("Phaser 多阶段同步演示")
                .success(phaser.isTerminated())
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(parties)
                .metrics(Map.of("phases", phases, "parties", parties,
                        "finalPhase", phaser.getPhase(), "terminated", phaser.isTerminated()))
                .logs(logs)
                .principle("Phaser：灵活的多阶段屏障\narriveAndAwaitAdvance()：到达并等待阶段推进\narriveAndDeregister()：到达后注销自己（不参与后续阶段）\nregister()：动态注册新参与者\nonAdvance()：阶段推进时的回调")
                .conclusion("⚠️ Phaser 比 CyclicBarrier 复杂，若不需要动态增减参与者，用 CyclicBarrier 更简单\n" +
                        "✅ 适合：参与者动态变化的多阶段计算\n" +
                        "✅ 可以替代 CountDownLatch（phases=1）和 CyclicBarrier（动态parties）")
                .build();
    }
}
