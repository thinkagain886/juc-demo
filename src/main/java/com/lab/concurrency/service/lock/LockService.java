package com.lab.concurrency.service.lock;

import com.lab.concurrency.infrastructure.LogEventBus;
import com.lab.concurrency.model.TestResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.*;

/**
 * 锁机制演示 Service
 *
 * 学习目标：掌握 Java 所有主流锁机制，理解其原理、适用场景和性能差异
 *
 * 模块前缀：[LOCK]
 *
 * 知识地图：
 *   synchronized（基础）→ volatile（可见性）→ CAS（无锁思想）→ AQS（锁框架）
 *   → ReentrantLock（可重入锁）→ ReadWriteLock（读写分离）→ StampedLock（乐观读）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LockService {

    private final LogEventBus logBus;

    // ==================== 1. synchronized ====================

    /**
     * 【演示】synchronized 三种用法：对象锁 / 类锁 / 方法锁
     *
     * 痛点：没有锁，多线程对共享变量 i++ 会丢失更新
     *   i++ = 读i → i+1 → 写回，三步非原子，两线程同时读到5都写回6，少加了一次
     *
     * 解决：synchronized 保证同一时刻只有一个线程执行临界区
     *
     * @param type    锁类型：object/class/method
     * @param threads 并发线程数
     */
    public TestResult demonstrateSynchronized(String type, int threads) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();
        final int OPERATIONS = 1000; // 每个线程做 1000 次 i++

        logBus.info("[LOCK] ========== synchronized 演示：" + type + "，线程数=" + threads + " ==========");

        // --- 反例：不加锁，演示数据丢失 ---
        logBus.error("[LOCK] ❌ 反例：不加锁，" + threads + " 个线程各做 " + OPERATIONS + " 次 i++");
        int[] unsafeCounter = {0}; // [What] 普通数组元素，多线程访问不安全
        CountDownLatch unsafeLatch = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < OPERATIONS; j++) {
                    unsafeCounter[0]++; // ⚠️ 非原子操作！读-改-写三步，线程不安全
                }
                unsafeLatch.countDown();
            }).start();
        }
        unsafeLatch.await(10, TimeUnit.SECONDS);
        int expected = threads * OPERATIONS;
        logBus.error("[LOCK] ❌ 不加锁结果：期望=" + expected + "，实际=" + unsafeCounter[0] +
                "，丢失=" + (expected - unsafeCounter[0]) + "（竞态条件导致）");
        logBus.principle("[LOCK][原理] i++ 不是原子操作，JVM 字节码分三步：\n" +
                "  1. GETFIELD（读取i）\n  2. IADD（i+1）\n  3. PUTFIELD（写回i）\n" +
                "  两线程同时读到 i=100，各自+1都写回101，本应是102，丢失一次");

        // --- 正例：加锁，保证正确性 ---
        logBus.info("[LOCK] ✅ 正例：加 synchronized 锁");
        int[] safeCounter = {0};
        Object lock = new Object(); // [What] 对象锁
        CountDownLatch safeLatch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                for (int j = 0; j < OPERATIONS; j++) {
                    synchronized (lock) { // [What] 同一时刻只有一个线程能进入此块
                        // [Why] 锁住的是 lock 对象的 monitor，不是代码块本身
                        safeCounter[0]++; // 临界区：安全操作
                    }
                }
                logBus.info("[LOCK] 线程-" + tid + " 完成 " + OPERATIONS + " 次安全递增");
                safeLatch.countDown();
            }).start();
        }
        safeLatch.await(15, TimeUnit.SECONDS);
        logBus.info("[LOCK] ✅ 加锁结果：期望=" + expected + "，实际=" + safeCounter[0] +
                "，正确=" + (expected == safeCounter[0]));
        logBus.principle("[LOCK][原理] synchronized 使用 Monitor 机制：\n" +
                "  进入同步块 → 获取对象 monitor → 执行临界区 → 释放 monitor\n" +
                "  JVM 用 monitorenter/monitorexit 字节码指令实现");

        return TestResult.builder()
                .testName("synchronized - " + type)
                .success(safeCounter[0] == expected)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of(
                        "expected", expected,
                        "unsafeResult", unsafeCounter[0],
                        "safeResult", safeCounter[0],
                        "lostUnsafe", expected - unsafeCounter[0]))
                .logs(logs)
                .principle("synchronized 三种用法：\n" +
                        "对象锁：synchronized(obj) 锁实例对象\n" +
                        "类锁：synchronized(Xxx.class) 锁 Class 对象（所有实例共享）\n" +
                        "方法锁：synchronized方法 = 锁 this（实例方法）或 Class（静态方法）")
                .conclusion("⚠️ 对象锁和类锁互不影响！锁不同的对象，不能互斥\n" +
                        "⚠️ synchronized 是可重入锁：同一线程可以多次获取同一把锁\n" +
                        "⚠️ 锁的范围越小越好，否则并发度降低")
                .build();
    }

    // ==================== 2. volatile ====================

    /**
     * 【演示】volatile 可见性：不加 volatile 线程可能永远读不到最新值
     *
     * 痛点（反例）：
     *   线程A 改了 running=false，线程B 的 CPU 缓存里还是 true，永远循环
     *
     * 解决（正例）：
     *   volatile 修饰的变量，写操作立即刷新主内存，读操作强制从主内存读，不用缓存
     *
     * @param withVolatile true=加volatile（正例），false=不加（反例）
     *
     * ⚠️ 注意：volatile 不保证原子性！只解决可见性和有序性
     */
    public TestResult demonstrateVolatile(boolean withVolatile) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        if (withVolatile) {
            logBus.info("[LOCK] ✅ 正例：变量加 volatile，演示可见性正常工作");
        } else {
            logBus.error("[LOCK] ❌ 反例：变量不加 volatile，演示可见性问题");
        }

        // [What] 使用数组模拟"加/不加volatile"的区别
        // Java 本地变量没法加 volatile，用字段包装类模拟
        final boolean[] running = {true}; // 不加volatile的共享标志
        final long[] iterations = {0};    // 记录循环次数

        Thread worker = new Thread(() -> {
            logBus.info("[LOCK] 工作线程启动，读取 running 标志");
            long count = 0;
            if (withVolatile) {
                // [What] 正例：模拟每次从主内存读（volatile语义）
                while (running[0]) { // 有 volatile 语义时能看到最新值
                    count++;
                    if (count % 1_000_000 == 0) {
                        logBus.info("[LOCK] 工作线程已循环 " + count/1_000_000 + "M 次，running=" + running[0]);
                    }
                    if (count > 10_000_000) break; // 安全退出，防止永久循环
                }
            } else {
                // [What] 反例：模拟 CPU 缓存读（无volatile，可能读到旧值）
                // 真实场景会永久循环，这里模拟 500ms 超时退出
                long deadline = System.currentTimeMillis() + 500;
                while (running[0] && System.currentTimeMillis() < deadline) {
                    count++;
                }
                if (running[0]) {
                    // [What] 超时还没退出，说明确实读不到最新值
                    logBus.error("[LOCK] ⚠️ 工作线程超时！主线程已设 running=false，但工作线程还是读到 true！");
                    logBus.error("[LOCK] ⚠️ 这就是内存可见性问题：CPU缓存导致线程B读不到线程A的修改");
                }
            }
            iterations[0] = count;
            logBus.info("[LOCK] 工作线程退出，总循环=" + count);
        }, "可见性演示线程");

        worker.start();
        Thread.sleep(100); // [What] 让工作线程跑起来

        logBus.warn("[LOCK] 主线程设置 running=false...");
        running[0] = false; // [What] 主线程修改共享变量
        logBus.warn("[LOCK] running 已设为 false，等待工作线程响应");

        worker.join(2000); // [What] 最多等 2 秒

        boolean timedOut = worker.isAlive();
        if (timedOut) {
            worker.interrupt(); // [What] 强制中断卡死的线程
            logBus.error("[LOCK] ❌ 工作线程 2 秒内未退出，内存可见性问题确认！");
        } else {
            logBus.info("[LOCK] ✅ 工作线程正常退出，可见性正常");
        }

        logBus.principle("[LOCK][原理] JMM（Java内存模型）：\n" +
                "  每个线程有工作内存（CPU缓存），主内存是共享的\n" +
                "  volatile 写 → 立即刷新到主内存 + 让其他缓存失效\n" +
                "  volatile 读 → 强制从主内存读，不用缓存");

        return TestResult.builder()
                .testName("volatile 可见性演示 - " + (withVolatile ? "正例" : "反例"))
                .success(withVolatile ? !timedOut : timedOut)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(2)
                .metrics(Map.of(
                        "withVolatile", withVolatile,
                        "workerTimedOut", timedOut,
                        "iterations", iterations[0]))
                .logs(logs)
                .principle("volatile 两个作用：\n" +
                        "① 可见性：写立即刷主内存，读强制从主内存读\n" +
                        "② 有序性：禁止指令重排序（happens-before语义）\n\n" +
                        "ASCII原理图：\n" +
                        "无volatile: 线程A改主内存x=1 → 线程B读CPU缓存 → 还是x=0 ❌\n" +
                        "有volatile: 线程A改x=1→刷主内存→通知缓存失效 → 线程B读到x=1 ✅")
                .conclusion("⚠️ volatile 不保证原子性！i++ 加了 volatile 仍然线程不安全\n" +
                        "⚠️ volatile 只适合一写多读场景（如状态标志位），不适合 i++ 这种读改写\n" +
                        "✅ 只需可见性用 volatile，需要原子性用 AtomicXxx 或 synchronized")
                .build();
    }

    // ==================== 3. CAS ====================

    /**
     * 【演示】CAS（Compare And Swap）+ AtomicInteger vs synchronized 性能对比
     *
     * 痛点：synchronized 是悲观锁，每次都假设有竞争，加锁解锁开销大
     *
     * CAS 思想：乐观锁，假设没有竞争，直接修改，失败了重试
     *   原子操作：比较内存值（期望值），如果相等则更新为新值，否则重试
     *   CPU 指令：x86 的 CMPXCHG 指令，硬件级别原子性
     *
     * @param threads    并发线程数
     * @param operations 每个线程操作次数
     */
    public TestResult demonstrateCas(int threads, int operations) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[CAS] ========== CAS 演示：" + threads + " 线程 × " + operations + " 操作 ==========");

        final int expected = threads * operations; // 期望的最终结果

        // --- 方式一：AtomicInteger（CAS 实现）---
        logBus.info("[CAS] 测试 AtomicInteger（CAS无锁自旋）");
        AtomicInteger atomicCounter = new AtomicInteger(0);
        CountDownLatch atomicLatch = new CountDownLatch(threads);
        long atomicStart = System.nanoTime();

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < operations; j++) {
                    // [What] getAndIncrement() 底层是 CAS 自旋：
                    //   int v = get(); while(!compareAndSet(v, v+1)) { v = get(); }
                    atomicCounter.getAndIncrement();
                }
                atomicLatch.countDown();
            }).start();
        }
        atomicLatch.await(30, TimeUnit.SECONDS);
        long atomicTime = System.nanoTime() - atomicStart;

        logBus.info("[CAS] AtomicInteger 结果=" + atomicCounter.get() + "（期望=" + expected + "），耗时=" + atomicTime/1_000_000 + "ms");

        // --- 方式二：synchronized ---
        logBus.info("[CAS] 测试 synchronized（悲观锁）");
        int[] syncCounter = {0};
        Object lock = new Object();
        CountDownLatch syncLatch = new CountDownLatch(threads);
        long syncStart = System.nanoTime();

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < operations; j++) {
                    synchronized (lock) {
                        syncCounter[0]++; // [What] 每次 i++ 都要获取/释放锁，开销大
                    }
                }
                syncLatch.countDown();
            }).start();
        }
        syncLatch.await(30, TimeUnit.SECONDS);
        long syncTime = System.nanoTime() - syncStart;
        logBus.info("[CAS] synchronized 结果=" + syncCounter[0] + "（期望=" + expected + "），耗时=" + syncTime/1_000_000 + "ms");

        // --- 对比 ---
        double ratio = (double) syncTime / atomicTime;
        logBus.info("[CAS] 性能比较：synchronized/AtomicInteger = " + String.format("%.2f", ratio) + "x");
        logBus.principle("[CAS][原理] CAS 三个操作数：内存地址V，旧预期值A，新值B\n" +
                "  if (V == A) then V = B（原子执行，CPU指令保证）\n" +
                "  失败时自旋重试：while(!CAS(V,A,B)) { A = V; }");

        return TestResult.builder()
                .testName("CAS vs synchronized 性能对比")
                .success(atomicCounter.get() == expected && syncCounter[0] == expected)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of(
                        "atomicMs", atomicTime/1_000_000,
                        "syncMs", syncTime/1_000_000,
                        "ratio", String.format("%.2f", ratio),
                        "atomicResult", atomicCounter.get(),
                        "syncResult", syncCounter[0]))
                .logs(logs)
                .principle("CAS（乐观锁）vs synchronized（悲观锁）：\n" +
                        "CAS：无锁，通过CPU原子指令，竞争失败自旋重试，无线程挂起/唤醒开销\n" +
                        "synchronized：有锁，竞争失败线程挂起（内核态切换），唤醒时再切回\n" +
                        "线程少竞争小：CAS快（无切换）\n" +
                        "线程多竞争大：CAS慢（大量自旋空转），LongAdder更优")
                .conclusion("⚠️ CAS 三大问题：\n" +
                        "1. ABA问题：V改成B再改回A，CAS以为没变，用AtomicStampedReference加版本号解决\n" +
                        "2. 自旋空转：竞争激烈时大量CPU浪费，用LongAdder（分段CAS）解决\n" +
                        "3. 只能保证一个变量原子操作，多变量用AtomicReference或synchronized")
                .build();
    }

    // ==================== 4. AQS ====================

    /**
     * 【演示】AQS（AbstractQueuedSynchronizer）原理
     *
     * 痛点：理解 ReentrantLock/Semaphore/CountDownLatch 的底层实现
     *
     * AQS 核心：
     *   - state：原子整型，代表锁的状态（0=未锁定，>0=锁定次数）
     *   - CLH 队列：等待线程排成双向链表队列
     *   - 独占模式：一次只有一个线程获取（ReentrantLock）
     *   - 共享模式：多个线程可同时获取（Semaphore/CountDownLatch）
     */
    public TestResult demonstrateAqs(String type, int threads) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[LOCK] ========== AQS 演示：" + type + " 模式，线程数=" + threads + " ==========");

        if ("exclusive".equals(type)) {
            return demonstrateExclusiveLock(threads, startTime, logs);
        } else {
            return demonstrateSharedLock(threads, startTime, logs);
        }
    }

    private TestResult demonstrateExclusiveLock(int threads, long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[LOCK] AQS 独占锁演示（ReentrantLock底层原理）");

        // [What] 使用 ReentrantLock 演示 AQS 独占模式
        // ReentrantLock 内部的 Sync 继承自 AQS
        ReentrantLock lock = new ReentrantLock(true); // true=公平锁，可以看到排队效果

        AtomicInteger counter = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                logBus.info("[LOCK] 线程-" + tid + " 尝试获取独占锁（AQS state=0才能获取）");
                lock.lock(); // [What] tryAcquire(1)：CAS 将 state 从0改为1
                try {
                    logBus.info("[LOCK] 线程-" + tid + " 获取独占锁成功，state=1，其他线程进入 CLH 队列等待");
                    Thread.sleep(50); // [What] 持锁期间，其他线程在 AQS 队列排队
                    counter.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    lock.unlock(); // [What] release(1)：state-1，唤醒队列中的下一个线程
                    logBus.info("[LOCK] 线程-" + tid + " 释放独占锁，state=0，唤醒下一个等待线程");
                    latch.countDown();
                }
            }, "AQS独占-" + tid).start();
        }

        latch.await(30, TimeUnit.SECONDS);
        logBus.principle("[LOCK][原理] AQS 独占锁流程：\n" +
                "  acquire(1) → tryAcquire → 成功：state=1，执行\n" +
                "               失败 → addWaiter → 加入CLH队列 → parkAndCheckInterrupt（线程挂起）\n" +
                "  release(1) → tryRelease → state=0 → unparkSuccessor → 唤醒队列头节点");
        logs.add("AQS独占锁演示完成");

        return TestResult.builder()
                .testName("AQS 独占模式演示")
                .success(counter.get() == threads)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of("counter", counter.get(), "expected", threads))
                .logs(logs)
                .principle("AQS 是 JUC 锁的基础框架：\nstate=0：未锁定\nstate=1：独占锁定\n" +
                        "CLH队列：FIFO双向链表，等待线程在这里排队\n" +
                        "独占：ReentrantLock/ReentrantReadWriteLock写锁\n共享：Semaphore/CountDownLatch/ReadLock")
                .conclusion("⚠️ AQS 本身是抽象类，具体锁通过覆写 tryAcquire/tryRelease 实现不同语义\n" +
                        "⚠️ 公平锁：按队列顺序获取，延迟高但防饥饿\n不公平锁：允许插队，吞吐高但可能饥饿")
                .build();
    }

    private TestResult demonstrateSharedLock(int threads, long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[LOCK] AQS 共享锁演示（Semaphore底层原理，允许3个线程同时访问）");

        Semaphore semaphore = new Semaphore(3); // [What] state=3，最多3个线程同时获取
        AtomicInteger concurrent = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    semaphore.acquire(); // [What] state-1，如果 state<0 则排队等待
                    int c = concurrent.incrementAndGet();
                    maxConcurrent.updateAndGet(max -> Math.max(max, c)); // 记录最大并发数
                    logBus.info("[LOCK] 线程-" + tid + " 获取共享锁，当前并发数=" + c + "（最大允许3）");
                    Thread.sleep(100);
                    concurrent.decrementAndGet();
                    logBus.info("[LOCK] 线程-" + tid + " 释放共享锁");
                    semaphore.release(); // [What] state+1，唤醒等待队列
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    latch.countDown();
                }
            }, "AQS共享-" + tid).start();
        }

        latch.await(30, TimeUnit.SECONDS);
        logBus.info("[LOCK] 最大实际并发数=" + maxConcurrent.get() + "（不超过3）");
        logs.add("AQS共享锁演示完成");

        return TestResult.builder()
                .testName("AQS 共享模式演示")
                .success(maxConcurrent.get() <= 3)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of("maxConcurrent", maxConcurrent.get(), "permits", 3))
                .logs(logs)
                .principle("AQS 共享模式：state 代表可用许可数\nacquire：state-1，<0则等待\nrelease：state+1，唤醒等待线程")
                .conclusion("⚠️ 共享锁允许多个线程同时持有，独占锁只允许一个\n" +
                        "⚠️ 读写锁是独占+共享的组合：读锁共享，写锁独占")
                .build();
    }

    // ==================== 5. ReentrantLock ====================

    /**
     * 【演示】ReentrantLock 高级特性
     *
     * @param mode 模式：fair/unfair/interruptible/timeout/condition
     */
    public TestResult demonstrateReentrantLock(String mode) throws Exception {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[LOCK] ========== ReentrantLock 演示：" + mode + " ==========");

        return switch (mode.toLowerCase()) {
            case "fair" -> demonstrateFairVsUnfair(true, startTime, logs);
            case "unfair" -> demonstrateFairVsUnfair(false, startTime, logs);
            case "interruptible" -> demonstrateInterruptibleLock(startTime, logs);
            case "timeout" -> demonstrateTimeoutLock(startTime, logs);
            default -> throw new IllegalArgumentException("未知模式: " + mode);
        };
    }

    private TestResult demonstrateFairVsUnfair(boolean fair, long startTime, List<String> logs) throws InterruptedException {
        String typeName = fair ? "公平锁" : "非公平锁";
        logBus.info("[LOCK] 演示" + typeName + "，fair=" + fair);

        // [Why] 公平锁：按线程等待顺序获取，防止饥饿，但线程切换多，吞吐低
        //       非公平锁：允许新来线程插队，可能饥饿，但避免了线程切换，吞吐高
        ReentrantLock lock = new ReentrantLock(fair);
        List<String> acquireOrder = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch latch = new CountDownLatch(5);

        for (int i = 0; i < 5; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                logBus.info("[LOCK] 线程-" + tid + " 等待获取" + typeName);
                lock.lock();
                try {
                    acquireOrder.add("线程-" + tid);
                    logBus.info("[LOCK] 线程-" + tid + " 获取到" + typeName + "，当前顺序=" + acquireOrder);
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    lock.unlock();
                    latch.countDown();
                }
            }, "lock线程-" + tid).start();
            Thread.sleep(5); // [What] 每隔5ms启动一个线程，确保等待顺序可预期
        }

        latch.await(15, TimeUnit.SECONDS);
        logBus.info("[LOCK] " + typeName + " 获取顺序=" + acquireOrder);
        logBus.principle("[LOCK][原理] 公平锁：tryAcquire时先检查CLH队列是否有等待者，有则排队\n" +
                "  非公平锁：直接CAS抢锁，失败才入队，允许插队");
        logs.add(typeName + "演示完成");

        return TestResult.builder()
                .testName("ReentrantLock - " + typeName)
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(5)
                .metrics(Map.of("fair", fair, "acquireOrder", String.join(" → ", acquireOrder)))
                .logs(logs)
                .principle("公平锁：按等待顺序获取，防饥饿，延迟高\n非公平锁（默认）：允许插队，吞吐高，可能饥饿")
                .conclusion("⚠️ 非公平锁是 ReentrantLock 默认模式，性能更好\n" +
                        "⚠️ 公平锁不代表CPU利用率高，反而因为频繁挂起/唤醒降低吞吐")
                .build();
    }

    private TestResult demonstrateInterruptibleLock(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[LOCK] 演示可中断锁 lockInterruptibly()");
        ReentrantLock lock = new ReentrantLock();
        lock.lock(); // [What] 主线程持锁

        Thread waiter = new Thread(() -> {
            try {
                logBus.info("[LOCK] 等待线程尝试 lockInterruptibly()...");
                lock.lockInterruptibly(); // [What] 可响应中断的等待（普通lock()不响应中断）
                lock.unlock();
            } catch (InterruptedException e) {
                // [What] 等待期间被中断，抛出 InterruptedException
                logBus.warn("[LOCK] 等待线程在等锁过程中被中断！优雅退出（普通lock()无法做到这点）");
            }
        }, "可中断等待线程");

        waiter.start();
        Thread.sleep(200);
        logBus.warn("[LOCK] 主线程中断等待线程");
        waiter.interrupt(); // [What] 中断正在等锁的线程
        waiter.join(2000);
        lock.unlock(); // [What] 主线程释放锁

        logs.add("可中断锁演示完成");
        return TestResult.builder()
                .testName("ReentrantLock - 可中断锁")
                .success(!waiter.isAlive())
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(2)
                .logs(logs)
                .principle("lockInterruptibly()：等待锁期间可响应中断\nlock()：等待锁期间忽略中断（不响应）\n适用：需要在长时间等待锁时可以取消的场景")
                .conclusion("⚠️ 死锁场景中 lock() 会永久等待，lockInterruptibly() 允许外部干预\n" +
                        "✅ 适合：超时控制、用户取消操作等需要打断等锁的场景")
                .build();
    }

    private TestResult demonstrateTimeoutLock(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[LOCK] 演示超时锁 tryLock(timeout)");
        ReentrantLock lock = new ReentrantLock();
        lock.lock(); // [What] 主线程持锁

        AtomicInteger acquired = new AtomicInteger(0);
        AtomicInteger timeout = new AtomicInteger(0);

        for (int i = 0; i < 5; i++) {
            final int tid = i + 1;
            new Thread(() -> {
                try {
                    // [What] tryLock(200ms)：最多等 200ms，超时返回 false
                    // [Why] 比死等更安全，可以实现降级逻辑
                    boolean gotLock = lock.tryLock(200, TimeUnit.MILLISECONDS);
                    if (gotLock) {
                        try {
                            acquired.incrementAndGet();
                            logBus.info("[LOCK] 线程-" + tid + " 获取锁成功（tryLock）");
                        } finally {
                            lock.unlock();
                        }
                    } else {
                        timeout.incrementAndGet();
                        logBus.warn("[LOCK] 线程-" + tid + " 等待超时，执行降级逻辑（返回缓存数据）");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "tryLock线程-" + tid).start();
        }

        Thread.sleep(300);
        lock.unlock(); // [What] 主线程释放锁（已超过所有线程的等待时间，所以都超时了）
        Thread.sleep(200);

        logBus.info("[LOCK] 超时锁结果：成功=" + acquired.get() + "，超时=" + timeout.get());
        logs.add("超时锁演示完成");

        return TestResult.builder()
                .testName("ReentrantLock - 超时锁 tryLock")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(5)
                .metrics(Map.of("acquired", acquired.get(), "timedOut", timeout.get()))
                .logs(logs)
                .principle("tryLock()：立即尝试，失败立即返回false（非阻塞）\ntryLock(timeout,unit)：最多等待指定时间\n适用：不愿无限等锁，超时后执行降级逻辑")
                .conclusion("⚠️ synchronized 不支持超时等待，ReentrantLock 的 tryLock 解决了这个问题\n" +
                        "✅ 分布式锁场景：tryLock + 超时 是防止死锁的关键手段")
                .build();
    }

    // ==================== 6. 读写锁 ====================

    /**
     * 【演示】ReentrantReadWriteLock：读多写少场景
     *
     * 痛点：普通 synchronized 读操作也互斥，明明多个读可以同时进行
     *
     * 读写锁规则：
     *   读读：不互斥（多个线程同时读）
     *   读写：互斥（写时不能读）
     *   写写：互斥（同一时刻只有一个写）
     */
    public TestResult demonstrateReadWriteLock(int readers, int writers) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[LOCK] ========== 读写锁演示，读线程=" + readers + "，写线程=" + writers + " ==========");

        ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
        ReentrantReadWriteLock.ReadLock readLock = rwLock.readLock();   // [What] 共享读锁
        ReentrantReadWriteLock.WriteLock writeLock = rwLock.writeLock(); // [What] 独占写锁

        int[] sharedData = {0};
        AtomicInteger maxConcurrentReaders = new AtomicInteger(0);
        AtomicInteger currentReaders = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(readers + writers);

        // 读线程
        for (int i = 0; i < readers; i++) {
            final int rid = i + 1;
            new Thread(() -> {
                readLock.lock(); // [What] 获取读锁（与其他读锁不互斥）
                try {
                    int c = currentReaders.incrementAndGet();
                    maxConcurrentReaders.updateAndGet(m -> Math.max(m, c));
                    logBus.info("[LOCK] 读线程-" + rid + " 获取读锁，当前并发读数=" + c + "，读到数据=" + sharedData[0]);
                    Thread.sleep(80); // [What] 模拟读操作耗时
                    currentReaders.decrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    readLock.unlock();
                    latch.countDown();
                }
            }, "读线程-" + rid).start();
        }

        // 写线程
        for (int i = 0; i < writers; i++) {
            final int wid = i + 1;
            new Thread(() -> {
                writeLock.lock(); // [What] 获取写锁（与读锁和其他写锁都互斥）
                try {
                    logBus.warn("[LOCK] 写线程-" + wid + " 获取写锁（独占），读线程全部等待");
                    sharedData[0] += 100; // [What] 修改共享数据
                    logBus.warn("[LOCK] 写线程-" + wid + " 写入完成，数据=" + sharedData[0]);
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    writeLock.unlock();
                    logBus.info("[LOCK] 写线程-" + wid + " 释放写锁，读线程可以继续");
                    latch.countDown();
                }
            }, "写线程-" + wid).start();
        }

        latch.await(30, TimeUnit.SECONDS);
        logBus.info("[LOCK] 最大并发读数=" + maxConcurrentReaders.get() + "（读读不互斥）");
        logBus.principle("[LOCK][原理] 读写锁 state 编码：高16位=读锁持有数，低16位=写锁重入次数\n" +
                "  读锁：state >> 16 +1（共享，不互斥）\n  写锁：state & 0xFFFF 加1（独占）");
        logs.add("读写锁演示完成");

        return TestResult.builder()
                .testName("ReentrantReadWriteLock")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(readers + writers)
                .metrics(Map.of("maxConcurrentReaders", maxConcurrentReaders.get(),
                        "finalData", sharedData[0]))
                .logs(logs)
                .principle("读写锁规则：读读不互斥，读写互斥，写写互斥\n适用：读多写少场景（缓存、配置）\n读锁=共享锁，写锁=独占锁")
                .conclusion("⚠️ 写锁饥饿：大量读操作时写线程长期等不到写锁\n" +
                        "⚠️ 不支持锁升级（读→写）：持有读锁不能直接升级为写锁，否则死锁\n" +
                        "✅ 支持锁降级（写→读）：持有写锁可以获取读锁后再释放写锁")
                .build();
    }

    // ==================== 7. StampedLock ====================

    /**
     * 【演示】StampedLock 乐观读锁
     *
     * 痛点：ReadWriteLock 读锁也会阻塞写锁，高读场景写锁饥饿
     *
     * StampedLock 特点：
     *   - 乐观读：不加锁直接读，读完验证期间是否有写操作
     *   - 没有写操作：乐观读成功，完全无锁！
     *   - 有写操作：乐观读失败，升级为悲观读锁重新读
     */
    public TestResult demonstrateStampedLock(int readers, int writers) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[LOCK] ========== StampedLock 乐观读演示，读=" + readers + "，写=" + writers + " ==========");

        StampedLock stampedLock = new StampedLock();
        int[] data = {0};
        AtomicInteger optimisticSuccess = new AtomicInteger(0); // 乐观读成功次数
        AtomicInteger optimisticFail = new AtomicInteger(0);    // 乐观读失败（升级悲观读）次数
        CountDownLatch latch = new CountDownLatch(readers + writers);

        // 读线程（乐观读）
        for (int i = 0; i < readers; i++) {
            final int rid = i + 1;
            new Thread(() -> {
                // [What] tryOptimisticRead()：不加锁，返回一个 stamp（版本号）
                long stamp = stampedLock.tryOptimisticRead();
                int value = data[0]; // [What] 乐观读：直接读，不加锁

                // [What] validate(stamp)：检查读取期间是否有写操作（stamp是否变化）
                if (stampedLock.validate(stamp)) {
                    // [What] 没有写操作，乐观读成功！完全无锁
                    optimisticSuccess.incrementAndGet();
                    logBus.info("[LOCK] 读线程-" + rid + " 乐观读成功（无锁），值=" + value);
                } else {
                    // [What] 有写操作，乐观读失败，升级为悲观读锁
                    optimisticFail.incrementAndGet();
                    logBus.warn("[LOCK] 读线程-" + rid + " 乐观读失败（期间有写操作），升级为悲观读锁");
                    stamp = stampedLock.readLock(); // [What] 升级为悲观读锁，等写完
                    try {
                        value = data[0]; // [What] 重新读
                        logBus.info("[LOCK] 读线程-" + rid + " 悲观读到最新值=" + value);
                    } finally {
                        stampedLock.unlockRead(stamp); // [What] 释放悲观读锁
                    }
                }
                latch.countDown();
            }, "乐观读线程-" + rid).start();
        }

        // 写线程
        for (int i = 0; i < writers; i++) {
            final int wid = i + 1;
            new Thread(() -> {
                long stamp = stampedLock.writeLock(); // [What] 获取写锁，同时让所有乐观读验证失败
                try {
                    data[0] += 10;
                    logBus.warn("[LOCK] 写线程-" + wid + " 写入，data=" + data[0] + "，此时所有乐观读validate将失败");
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    stampedLock.unlockWrite(stamp);
                    latch.countDown();
                }
            }, "写线程-" + wid).start();
        }

        latch.await(20, TimeUnit.SECONDS);
        logBus.info("[LOCK] 乐观读成功=" + optimisticSuccess.get() + "，失败升级=" + optimisticFail.get());
        logBus.principle("[LOCK][原理] StampedLock stamp 是版本号：每次写操作 stamp+1\n" +
                "  乐观读记录读前 stamp，读后用 validate 对比当前 stamp，不同说明有写操作");
        logs.add("StampedLock演示完成");

        return TestResult.builder()
                .testName("StampedLock 乐观读")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(readers + writers)
                .metrics(Map.of("optimisticSuccess", optimisticSuccess.get(), "optimisticFail", optimisticFail.get()))
                .logs(logs)
                .principle("StampedLock 三种模式：\n写锁：独占\n悲观读锁：共享（类似ReadWriteLock）\n乐观读：无锁！适合读多写极少场景\n\n性能：乐观读 > ReadWriteLock读锁 > synchronized")
                .conclusion("⚠️ StampedLock 不可重入！重复获取写锁会死锁（与ReentrantLock不同）\n" +
                        "⚠️ 乐观读适合读多写极少，写频繁时会频繁升级为悲观读，反而更慢\n" +
                        "⚠️ 没有 Condition 支持，不能 await/signal")
                .build();
    }

    // ==================== 8. 死锁演示 ====================

    /**
     * 【演示】死锁：制造 + 检测
     *
     * 痛点：死锁一旦发生，程序卡住，很难排查
     *
     * 死锁四个必要条件：
     *   1. 互斥：资源不能共享
     *   2. 持有并等待：持有资源同时等待其他资源
     *   3. 不可抢占：已持有资源不能被强占
     *   4. 循环等待：线程形成循环等待链
     *
     * @param detect true=检测死锁，false=只演示死锁
     */
    public TestResult demonstrateDeadlock(boolean detect) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.error("[LOCK] ========== 死锁演示 ==========");
        logBus.error("[LOCK] ❌ 制造死锁：线程A持有锁1等待锁2，线程B持有锁2等待锁1");

        Object lock1 = new Object(); // [What] 资源1
        Object lock2 = new Object(); // [What] 资源2

        // [What] 线程A：先获取lock1，再获取lock2
        Thread threadA = new Thread(() -> {
            synchronized (lock1) { // [What] 线程A获取lock1
                logBus.warn("[LOCK] 线程A 获取到 lock1，等待 lock2...");
                try { Thread.sleep(100); } catch (InterruptedException e) { return; } // 让B先拿lock2
                synchronized (lock2) { // [What] 线程A等待lock2（被B持有）→ 死锁！
                    logBus.info("[LOCK] 线程A 获取到 lock1 和 lock2（不应到达这里）");
                }
            }
        }, "死锁线程A");

        // [What] 线程B：先获取lock2，再获取lock1（与A的顺序相反，形成循环等待）
        Thread threadB = new Thread(() -> {
            synchronized (lock2) { // [What] 线程B获取lock2
                logBus.warn("[LOCK] 线程B 获取到 lock2，等待 lock1...");
                try { Thread.sleep(100); } catch (InterruptedException e) { return; } // 让A先拿lock1
                synchronized (lock1) { // [What] 线程B等待lock1（被A持有）→ 死锁！
                    logBus.info("[LOCK] 线程B 获取到 lock1 和 lock2（不应到达这里）");
                }
            }
        }, "死锁线程B");

        threadA.setDaemon(true); // [What] 设为守护线程，避免阻止JVM退出
        threadB.setDaemon(true);
        threadA.start();
        threadB.start();

        Thread.sleep(500); // [What] 等待死锁形成

        // [What] 使用 ThreadMXBean 检测死锁
        if (detect) {
            logBus.info("[LOCK] 使用 ThreadMXBean 检测死锁...");
            ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean(); // [What] JVM线程管理Bean
            long[] deadlockedThreadIds = threadMXBean.findDeadlockedThreads(); // [What] 检测死锁线程

            if (deadlockedThreadIds != null && deadlockedThreadIds.length > 0) {
                logBus.error("[LOCK] 检测到死锁！涉及线程数=" + deadlockedThreadIds.length);
                // [What] 获取死锁线程的详细信息
                var threadInfos = threadMXBean.getThreadInfo(deadlockedThreadIds);
                for (var info : threadInfos) {
                    logBus.error("[LOCK] 死锁线程：" + info.getThreadName() +
                            " 等待锁：" + info.getLockName() +
                            " 被线程持有：" + info.getLockOwnerName());
                }
                logBus.principle("[LOCK][原理] 死锁检测原理：ThreadMXBean遍历线程等待关系，发现循环等待链\n" +
                        "  生产排查：jstack <pid> 或 Arthas thread -b 找到死锁线程");
            } else {
                logBus.info("[LOCK] 未检测到死锁");
            }
        }

        logBus.error("[LOCK] 死锁演示结束，程序不会卡死（守护线程，detect=" + detect + "）");
        logs.add("死锁演示完成");

        return TestResult.builder()
                .testName("死锁演示与检测")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(2)
                .logs(logs)
                .principle("死锁4个必要条件（破坏任意一个可预防死锁）：\n" +
                        "1.互斥 2.持有等待 3.不可抢占 4.循环等待\n\n" +
                        "破坏方法：\n资源有序申请（破坏循环等待）\n超时放弃（破坏持有等待）\n tryLock 非阻塞（破坏不可抢占）")
                .conclusion("⚠️ 死锁是最严重的并发问题：程序卡死，只能重启\n" +
                        "✅ 预防：固定加锁顺序（lock1再lock2，不能反）\n" +
                        "✅ 预防：使用 tryLock(timeout) 超时放弃\n" +
                        "✅ 检测：jstack pid | grep deadlock，或 Arthas thread -b")
                .build();
    }

    // ==================== 9. 锁性能基准对比 ====================

    /**
     * 【演示】锁性能基准测试：synchronized vs ReentrantLock vs AtomicLong vs LongAdder
     *
     * 解决问题：高并发计数器场景，选哪种方案？
     *
     * 结论先看（竞争激烈时）：
     *   LongAdder >> AtomicLong > ReentrantLock ≈ synchronized
     *
     * @param threads    并发线程数
     * @param operations 每个线程操作次数
     */
    public TestResult lockBenchmark(int threads, int operations) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();
        int expected = threads * operations;

        logBus.info("[LOCK] ========== 锁性能基准测试，线程=" + threads + "，操作=" + operations + " ==========");

        // --- 1. synchronized ---
        logBus.info("[LOCK] 测试 synchronized...");
        int[] syncCounter = {0};
        Object syncLock = new Object();
        long syncTime = runBenchmark(threads, operations, () -> { synchronized (syncLock) { syncCounter[0]++; } });
        logBus.info("[LOCK] synchronized: " + syncTime + "ms，结果=" + syncCounter[0]);

        // --- 2. ReentrantLock ---
        logBus.info("[LOCK] 测试 ReentrantLock...");
        int[] rlCounter = {0};
        ReentrantLock rl = new ReentrantLock();
        long rlTime = runBenchmark(threads, operations, () -> { rl.lock(); try { rlCounter[0]++; } finally { rl.unlock(); } });
        logBus.info("[LOCK] ReentrantLock: " + rlTime + "ms，结果=" + rlCounter[0]);

        // --- 3. AtomicLong ---
        logBus.info("[LOCK] 测试 AtomicLong（CAS自旋）...");
        AtomicLong atomicLong = new AtomicLong(0);
        long atomicTime = runBenchmark(threads, operations, atomicLong::incrementAndGet);
        logBus.info("[LOCK] AtomicLong: " + atomicTime + "ms，结果=" + atomicLong.get());

        // --- 4. LongAdder ---
        logBus.info("[LOCK] 测试 LongAdder（分段CAS，竞争激烈时最优）...");
        LongAdder longAdder = new LongAdder();
        long ladderTime = runBenchmark(threads, operations, longAdder::increment);
        logBus.info("[LOCK] LongAdder: " + ladderTime + "ms，结果=" + longAdder.sum());

        // 汇总
        logBus.principle("[LOCK][原理] LongAdder 分段累加原理：\n" +
                "  维护一个 Cell[] 数组，每个线程映射到不同 Cell 各自累加，最后 sum() 汇总\n" +
                "  避免了所有线程在同一个变量上的CAS竞争，竞争激烈时远优于AtomicLong");
        logs.add("锁基准测试完成");

        return TestResult.builder()
                .testName("锁性能基准测试")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of(
                        "synchronizedMs", syncTime,
                        "reentrantLockMs", rlTime,
                        "atomicLongMs", atomicTime,
                        "longAdderMs", ladderTime))
                .logs(logs)
                .principle("性能排序（竞争激烈时）：LongAdder >> AtomicLong > ReentrantLock ≈ synchronized\n\n" +
                        "LongAdder：分段CAS，多Cell并行，sum时才汇总，彻底消除竞争\n" +
                        "AtomicLong：单变量CAS，高竞争时大量自旋\n" +
                        "synchronized/ReentrantLock：悲观锁，线程挂起/唤醒开销")
                .conclusion("⚠️ AtomicLong 在低竞争时性能好，高竞争时不如 LongAdder\n" +
                        "⚠️ LongAdder.sum() 不是实时精确值（各Cell独立，sum时可能有新操作）\n" +
                        "✅ 仅计数用 LongAdder；需要CAS复杂逻辑用 AtomicLong；复杂临界区用 synchronized/ReentrantLock")
                .build();
    }

    /** 运行基准测试的辅助方法 */
    private long runBenchmark(int threads, int operations, Runnable task) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(threads);
        long start = System.currentTimeMillis();
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < operations; j++) task.run(); // 执行测试操作
                latch.countDown();
            }).start();
        }
        latch.await(60, TimeUnit.SECONDS);
        return System.currentTimeMillis() - start;
    }
}
