package com.lab.concurrency.service.thread;

import com.lab.concurrency.infrastructure.LogEventBus;
import com.lab.concurrency.model.TestResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 线程基础演示 Service
 *
 * 学习目标：掌握 Java 线程的创建方式、生命周期、中断机制、线程通信
 *
 * 模块前缀：[THREAD]
 *
 * 知识地图位置：线程基础（所有并发知识的起点）
 *   线程基础 → synchronized → volatile → CAS → AQS → 线程池
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ThreadService {

    private final LogEventBus logBus; // [What] SSE 日志广播中心，用于实时推送日志到前端

    // ==================== 1. 线程创建三种方式 ====================

    /**
     * 【演示】线程创建的三种方式对比
     *
     * 解决问题：Java 中如何创建一个新线程？有几种方式？有什么区别？
     *
     * 结论先看：
     *   - Thread：最简单，但 Java 单继承限制，实际很少用
     *   - Runnable：推荐，解耦任务逻辑和线程，支持多接口实现
     *   - Callable：有返回值，配合 Future 使用，适合需要获取结果的异步任务
     *
     * @param type 创建方式：thread / runnable / callable
     * ⚠️ 注意：start() 和 run() 的区别！
     *   调用 run() 只是普通方法调用，不会创建新线程，在当前线程执行
     *   调用 start() 才会真正创建操作系统线程并异步执行 run()
     */
    public TestResult createThread(String type) {
        // [What] 记录测试开始时间，用于计算总耗时
        long startTime = System.currentTimeMillis();

        // [What] 收集执行过程日志，最终放入 TestResult.logs 返回给前端
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD] ========== 开始演示线程创建方式：" + type + " ==========");
        log.info("[THREAD] 开始演示线程创建，type={}", type);

        String result; // [What] 存储线程执行结果

        try {
            result = switch (type.toLowerCase()) {
                case "thread" -> demonstrateThreadClass(logs);
                case "runnable" -> demonstrateRunnable(logs);
                case "callable" -> demonstrateCallable(logs);
                default -> throw new IllegalArgumentException("未知类型: " + type);
            };
        } catch (Exception e) {
            // [What] 捕获异常，避免测试崩溃，返回错误信息
            logBus.error("[THREAD] 演示出错：" + e.getMessage());
            log.error("[THREAD] 演示出错", e);
            result = "演示出错: " + e.getMessage();
        }

        long duration = System.currentTimeMillis() - startTime; // [What] 计算耗时
        logBus.principle("[THREAD][原理] 三种方式本质都是通过 Thread 执行，Runnable/Callable 只是任务接口，线程本身仍由 Thread 管理");

        return TestResult.builder()
                .testName("线程创建方式对比 - " + type)
                .success(true)
                .durationMs(duration)
                .threadCount(1)
                .metrics(Map.of("type", type, "result", result))
                .logs(logs)
                .principle("三种线程创建方式：\n" +
                        "① Thread类：继承Thread，覆写run()，调用start()启动\n" +
                        "② Runnable接口：实现run()，传给Thread构造器，推荐！解耦任务与线程\n" +
                        "③ Callable接口：实现call()，有返回值，配合FutureTask/线程池使用")
                .conclusion("⚠️ 误区1：直接调用 thread.run() 不会创建新线程，只是普通方法调用！必须调用 start()\n" +
                        "⚠️ 误区2：一个 Thread 对象只能 start() 一次，重复调用抛 IllegalThreadStateException\n" +
                        "✅ 实际开发：不推荐直接 new Thread，应使用线程池（ThreadPoolExecutor）管理线程")
                .build();
    }

    /** 方式一：继承 Thread 类 */
    private String demonstrateThreadClass(List<String> logs) throws InterruptedException {
        logBus.info("[THREAD] 方式一：继承 Thread 类");

        // [What] 匿名内部类继承 Thread，覆写 run() 方法
        // [Why] 实际开发中很少这样用，因为 Java 单继承限制，继承了 Thread 就不能再继承其他类
        Thread thread = new Thread() {
            @Override
            public void run() {
                // [What] run() 里的代码在新线程中执行
                String threadInfo = String.format("线程名=%s, ID=%d, 优先级=%d",
                        getName(), getId(), getPriority());
                logBus.info("[THREAD] 继承Thread方式 → " + threadInfo + " 正在执行任务");
                log.debug("[THREAD] Thread方式执行，{}", threadInfo);
            }
        };

        // [What] 设置线程名，方便日志识别
        thread.setName("演示-Thread方式");

        logBus.info("[THREAD] 调用 start() 前，线程状态=" + thread.getState()); // NEW 状态
        thread.start(); // [What] start() 创建操作系统线程，异步执行 run()
        logBus.info("[THREAD] 调用 start() 后，线程状态=" + thread.getState()); // RUNNABLE 状态

        thread.join(); // [What] 等待该线程执行完毕，才继续往下走

        logBus.info("[THREAD] join() 后，线程状态=" + thread.getState()); // TERMINATED 状态
        logs.add("继承Thread类方式演示完成");
        return "Thread方式：线程ID=" + thread.getId();
    }

    /** 方式二：实现 Runnable 接口 */
    private String demonstrateRunnable(List<String> logs) throws InterruptedException {
        logBus.info("[THREAD] 方式二：实现 Runnable 接口");

        // [What] Lambda 表达式实现 Runnable 接口（函数式接口，只有一个抽象方法）
        // [Why] 推荐此方式：任务逻辑（Runnable）与线程管理（Thread）分离，符合单一职责
        Runnable task = () -> {
            String name = Thread.currentThread().getName(); // [What] 获取当前执行线程名
            logBus.info("[THREAD] Runnable方式 → 线程名=" + name + " 正在执行任务");
            log.debug("[THREAD] Runnable方式执行，线程={}", name);
        };

        // [What] Runnable 本身不创建线程，需要包装在 Thread 中
        Thread thread = new Thread(task, "演示-Runnable方式");

        thread.start(); // [What] 启动线程，执行 Runnable.run()
        thread.join();  // [What] 等待执行完毕

        logs.add("Runnable接口方式演示完成");
        return "Runnable方式：任务已完成";
    }

    /** 方式三：实现 Callable 接口（有返回值） */
    private String demonstrateCallable(List<String> logs) throws Exception {
        logBus.info("[THREAD] 方式三：实现 Callable 接口（有返回值）");

        // [What] Callable 与 Runnable 的区别：call() 有返回值，且可以抛出受检异常
        Callable<Integer> task = () -> {
            String name = Thread.currentThread().getName();
            logBus.info("[THREAD] Callable方式 → 线程=" + name + " 开始计算");
            Thread.sleep(100); // [What] 模拟耗时计算
            int result = 42;   // [What] 模拟计算结果
            logBus.info("[THREAD] Callable方式 → 计算完成，结果=" + result);
            return result;
        };

        // [What] FutureTask 包装 Callable，同时实现了 Runnable（可传给Thread）和 Future（可获取结果）
        FutureTask<Integer> futureTask = new FutureTask<>(task);

        Thread thread = new Thread(futureTask, "演示-Callable方式");
        thread.start(); // [What] 启动线程

        logBus.info("[THREAD] 主线程继续执行其他工作（异步特性）...");
        // [What] get(timeout) 阻塞等待 Callable 结果，最多等 5 秒
        // [Why] 生产环境必须带超时：任务若因死锁/网络卡死，无超时的 get() 会让调用方线程永久挂死
        // [Diff] get() vs get(5, SECONDS)：
        //   futureTask.get()               无限等待，任务不结束则线程永远阻塞
        //   futureTask.get(5, SECONDS)     超时抛 TimeoutException，调用方可降级处理，防止线程泄漏
        // ❌ 危险：如果任务因为某种原因卡死（死锁、网络超时等），调用方线程永远不会返回
        //futureTask.get()  安全处理：
        // // ✅ 安全：超时后能感知异常并做降级处理
        // try {
        //     Integer result = futureTask.get(5, TimeUnit.SECONDS);
        // } catch (TimeoutException e) {
        //     futureTask.cancel(true); // 取消任务
        //     return 默认值;           // 降级兜底
        // }
        Integer result = futureTask.get(5, TimeUnit.SECONDS);
        logBus.info("[THREAD] Callable结果=" + result + "（通过 FutureTask.get() 获取）");
        logBus.principle("[THREAD][原理] Callable 配合 Future 实现异步编程基础：提交任务→继续做其他事→需要时取结果");

        logs.add("Callable接口方式演示完成，结果=" + result);
        return "Callable方式：返回值=" + result;
    }

    // ==================== 2. 线程生命周期 ====================

    /**
     * 【演示】线程六种状态及转换
     *
     * 解决问题：线程从创建到销毁经历哪些状态？什么操作触发状态转换？
     *
     * 状态机：
     *   NEW → RUNNABLE ← → BLOCKED（等待 synchronized 锁）
     *                  ← → WAITING（wait()/join()/park()无超时）
     *                  ← → TIMED_WAITING（sleep()/wait(N)/join(N)）
     *                  → TERMINATED
     *
     * ⚠️ 注意：RUNNABLE 包含两种子状态：就绪（等待CPU）和运行中（占用CPU）
     *   Java 层面无法区分，操作系统层面可以区分
     */
    public TestResult demonstrateLifecycle() throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD] ========== 开始演示线程生命周期 ==========");

        // [What] 对象锁，用于演示 BLOCKED 状态
        Object lock = new Object();

        // [What] 先创建一个线程持有锁，让另一个线程进入 BLOCKED
        Thread lockHolder = new Thread(() -> {
            synchronized (lock) { // [What] 持有 lock 对象的监视器锁
                logBus.info("[THREAD] lockHolder 已持有锁，等待 2 秒（模拟长时间持锁）");
                try {
                    Thread.sleep(2000); // [What] 持锁期间 sleep，让另一个线程变成 BLOCKED
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); // [Why] 中断后重新设置中断标志，不吞掉中断
                }
                logBus.info("[THREAD] lockHolder 释放锁");
            }
        }, "锁持有线程");

        // [What] 这个线程会因等不到锁而进入 BLOCKED 状态
        Thread blockedThread = new Thread(() -> {
            logBus.info("[THREAD] blockedThread 尝试获取锁...");
            synchronized (lock) { // [What] 等待 lockHolder 释放锁，此时状态变为 BLOCKED
                logBus.info("[THREAD] blockedThread 获取到锁，执行完毕");
            }
        }, "阻塞演示线程");

        // [What] 演示 WAITING 状态的线程
        Object waitLock = new Object();
        Thread waitingThread = new Thread(() -> {
            synchronized (waitLock) {
                try {
                    logBus.info("[THREAD] waitingThread 调用 wait()，进入 WAITING 状态");
                    waitLock.wait(); // [What] 释放锁并进入无限等待，需要其他线程 notify() 唤醒
                    logBus.info("[THREAD] waitingThread 被唤醒，继续执行");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "等待演示线程");

        // ---- 开始观察状态变化 ----

        // NEW 状态：线程对象已创建，尚未调用 start()
        logBus.info("[THREAD] blockedThread 状态（未start）= " + blockedThread.getState()); // NEW

        lockHolder.start();   // [What] 先让 lockHolder 拿到锁
        Thread.sleep(100);    // [What] 等待 lockHolder 确实拿到锁
        blockedThread.start();// [What] 启动后因拿不到锁而 BLOCKED
        waitingThread.start();// [What] 启动后调用 wait() 进入 WAITING
        Thread.sleep(200);    // [What] 等待状态稳定

        // 观察各线程状态
        logBus.info("[THREAD] lockHolder 状态=" + lockHolder.getState());     // TIMED_WAITING（sleep中）
        logBus.info("[THREAD] blockedThread 状态=" + blockedThread.getState()); // BLOCKED（等锁）
        logBus.info("[THREAD] waitingThread 状态=" + waitingThread.getState()); // WAITING（wait中）

        logBus.principle("[THREAD][原理] BLOCKED vs WAITING 的区别：\n" +
                "  BLOCKED：等待获取 synchronized 锁（被动阻塞，锁释放后自动竞争）\n" +
                "  WAITING：主动调用 wait()/join()/park()，需要显式 notify()/notifyAll() 唤醒");

        // [What] 唤醒 waitingThread
        synchronized (waitLock) {
            waitLock.notifyAll(); // [What] 唤醒所有在 waitLock 上等待的线程
            logBus.info("[THREAD] 已调用 notifyAll()，waitingThread 将从 WAITING → RUNNABLE");
        }

        // [What] 等待所有线程执行完毕
        lockHolder.join();
        blockedThread.join();
        waitingThread.join();

        logBus.info("[THREAD] 所有线程执行完毕");
        logBus.info("[THREAD] lockHolder 最终状态=" + lockHolder.getState()); // TERMINATED
        logs.add("线程生命周期演示完成");

        return TestResult.builder()
                .testName("线程生命周期演示")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(3)
                .logs(logs)
                .principle("线程六种状态：\nNEW→创建未启动\nRUNNABLE→运行中（含就绪）\nBLOCKED→等synchronized锁\nWAITING→wait/join无限等待\nTIMED_WAITING→sleep/wait(N)定时等待\nTERMINATED→执行完毕")
                .conclusion("⚠️ RUNNABLE 不等于正在使用CPU！就绪和运行都是RUNNABLE\n" +
                        "⚠️ sleep() 不释放锁，wait() 会释放锁！这是最常见的混淆点\n" +
                        "⚠️ TERMINATED 后不能再 start()，否则抛 IllegalThreadStateException")
                .build();
    }

    // ==================== 3. 线程中断 ====================

    /**
     * 【演示】线程中断机制：interrupt() / isInterrupted() / interrupted()
     *
     * 解决问题：如何优雅地停止一个正在运行的线程？
     *
     * 结论先看：
     *   Java 不能强制停止线程（stop() 已废弃），只能发送"中断信号"，线程自己决定是否响应
     *
     * 三个方法的区别：
     *   interrupt()        → 实例方法，给目标线程设置中断标志（不会真正中断，只是发信号）
     *   isInterrupted()    → 实例方法，检查中断标志，不清除标志
     *   interrupted()      → 静态方法，检查当前线程中断标志，并清除标志（只能用一次）
     *
     * ⚠️ 注意：如果线程在 sleep()/wait()/join() 中被中断，会抛 InterruptedException 并清除中断标志
     *   必须在 catch 块中重新调用 interrupt()，否则中断信号丢失
     */
    public TestResult demonstrateInterrupt() throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD] ========== 开始演示线程中断机制 ==========");

        // [What] 演示1：在运行中的循环里检查中断标志
        Thread runningThread = new Thread(() -> {
            logBus.info("[THREAD] 工作线程启动，开始循环执行任务");
            int count = 0;
            // [What] isInterrupted() 检查中断标志，这是"协作式中断"的标准写法
            // [Why] 必须主动检查，Java 不会强制停止线程
            while (!Thread.currentThread().isInterrupted()) {
                count++;
                // [What] 每 5 次打一条日志（循环有 sleep，不会刷爆 SSE）
                // ⚠️ [Warn] 不能每次都 logBus.info()：50ms 紧密循环会产生几万条消息，打爆浏览器
                if (count % 5 == 0) {
                    logBus.info("[THREAD] 工作线程执行中，round=" + count);
                }
                try {
                    Thread.sleep(10); // [What] 每轮稍作暂停，让中断信号有机会被检测到，同时控制日志频率
                } catch (InterruptedException e) {
                    // ⚠️ [Warn] 不能在这里立即 interrupt()！
                    //   Thread 处于中断状态时做 NIO I/O（如 SSE 推送）会触发 ClosedByInterruptException
                    //   正确做法：先完成所有 IO，再重新设置中断标志
                    break; // [What] 先跳出循环，后续统一处理
                }
            }
            // [What] 清除中断标志（Thread.interrupted() 会清除并返回旧值），确保 SSE 推送正常
            // [Principle] NIO channel 遇到已中断线程会直接抛 ClosedByInterruptException 并关闭连接
            Thread.interrupted();
            logBus.warn("[THREAD] 工作线程检测到中断信号，优雅停止，共执行 " + count + " 轮");
            Thread.currentThread().interrupt(); // [What] IO 完成后重新设置中断标志，通知调用者
            log.info("[THREAD] 线程中断后停止，count={}", count);
        }, "中断演示线程");

        runningThread.start();
        Thread.sleep(150); // [What] 让线程跑几轮，可以看到几条日志输出

        logBus.warn("[THREAD] 主线程调用 interrupt()，发送中断信号");
        runningThread.interrupt(); // [What] 仅设置中断标志，不会立刻停止线程

        runningThread.join(); // [What] 等待线程响应中断并退出

        // [What] 演示2：sleep() 中被中断
        logBus.info("[THREAD] 演示2：sleep() 中被中断（会抛 InterruptedException）");
        Thread sleepingThread = new Thread(() -> {
            try {
                logBus.info("[THREAD] sleepThread 开始 sleep(5000)...");
                Thread.sleep(5000); // [What] 模拟长时间等待
                logBus.info("[THREAD] sleepThread sleep 正常结束（不应到达这里）");
            } catch (InterruptedException e) {
                // [What] sleep() 期间被 interrupt()，会抛此异常并自动清除中断标志
                // ⚠️ [Warn] 必须先做 SSE 推送（NIO I/O），再重新设置中断标志！
                //   如果先 interrupt() 后再做 I/O，NIO channel 会因检测到中断状态而抛
                //   ClosedByInterruptException，导致 SSE 连接被强制关闭
                // [What] 先做所有 SSE 推送，再重设中断标志（规避 NIO ClosedByInterruptException）
                logBus.error("[THREAD] sleepThread 在 sleep 中被中断！InterruptedException 已捕获");
                logBus.warn("[THREAD] 即将重新设置中断标志（设置后 isInterrupted 将变为 true）");
                Thread.currentThread().interrupt(); // [What] IO 完成后最后重新设置中断标志
            }
        }, "sleep中断演示线程");

        sleepingThread.start();
        Thread.sleep(200); // [What] 让 sleepThread 进入 sleep
        sleepingThread.interrupt(); // [What] 中断 sleep，触发 InterruptedException
        sleepingThread.join();

        logBus.principle("[THREAD][原理] 中断是协作机制：发送者调用 interrupt() 设置标志，接收者主动检查并响应\n" +
                "  不像 stop() 强制终止，中断让线程有机会做清理工作再退出");
        logs.add("线程中断演示完成");

        return TestResult.builder()
                .testName("线程中断机制演示")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(2)
                .logs(logs)
                .principle("interrupt() 只是设置中断标志位，不会强制停止线程\n" +
                        "isInterrupted() 检查标志（不清除）\n" +
                        "interrupted() 检查标志（同时清除，只能检测一次）\n" +
                        "sleep()/wait() 期间被中断 → 抛 InterruptedException + 清除标志")
                .conclusion("⚠️ 捕获 InterruptedException 后必须重新 interrupt()，否则中断信号丢失\n" +
                        "⚠️ stop() 已废弃，因为它会立即终止线程，不给资源清理的机会\n" +
                        "✅ 正确做法：循环中检查 isInterrupted()，或捕获 InterruptedException 后退出")
                .build();
    }

    // ==================== 4. 生产者-消费者（wait/notify） ====================

    /**
     * 【演示】wait() / notify() / notifyAll() 线程通信
     *
     * 解决问题：多线程之间如何协调工作，一个线程等待另一个线程完成某件事？
     *
     * 经典场景：生产者-消费者模型
     *   - 共享缓冲区（有界队列）
     *   - 缓冲区满时，生产者等待
     *   - 缓冲区空时，消费者等待
     *
     * ⚠️ 注意：wait() 必须在 synchronized 块内调用，否则抛 IllegalMonitorStateException
     *
     * @param producers 生产者线程数
     * @param consumers 消费者线程数
     */
    public TestResult demonstrateProducerConsumer(int producers, int consumers) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD] ========== 生产者-消费者演示，生产者=" + producers + "，消费者=" + consumers + " ==========");

        // [What] 共享缓冲区（有界队列），容量为 5
        // [Why] 使用普通 LinkedList + synchronized，而非 BlockingQueue，是为了演示 wait/notify 原理
        final int BUFFER_CAPACITY = 5;
        final LinkedList<Integer> buffer = new LinkedList<>();

        // [What] 生产总数和消费总数计数器
        AtomicInteger produced = new AtomicInteger(0);
        AtomicInteger consumed = new AtomicInteger(0);

        final int TOTAL_ITEMS = 20; // [What] 每个生产者生产 20 个数据

        // [What] CountDownLatch：等待所有生产者和消费者线程完成
        CountDownLatch latch = new CountDownLatch(producers + consumers);

        // 创建生产者线程
        for (int i = 0; i < producers; i++) {
            final int producerId = i + 1; // [What] Lambda 中使用的变量必须是 effectively final
            new Thread(() -> {
                for (int j = 0; j < TOTAL_ITEMS; j++) {
                    int item = produced.incrementAndGet(); // [What] 原子递增，生成生产序号
                    logBus.info("[THREAD] 生产者" + producerId + " 尝试获取锁：" + item);
                    synchronized (buffer) { // [What] 必须持有 buffer 锁才能调用 wait/notify
                        // [What] while 循环而非 if，防止虚假唤醒（spurious wakeup）
                        // [Why] 虚假唤醒：线程在没有被 notify 的情况下自动醒来，必须重新检查条件
                        while (buffer.size() >= BUFFER_CAPACITY) {
                            try {
                                logBus.warn("[THREAD] 生产者" + producerId + " 缓冲区满(" + buffer.size() + "/" + BUFFER_CAPACITY + ")，等待消费者消费");
                                buffer.wait(); // [What] 释放 buffer 锁，进入等待，等消费者 notify
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        buffer.addLast(item); // [What] 生产数据放入缓冲区末尾
                        logBus.info("[THREAD] 生产者" + producerId + " 生产了 item=" + item + "，缓冲区大小=" + buffer.size());
                        buffer.notifyAll(); // [What] 通知所有等待的消费者"缓冲区有数据了"
                    }
                }
                latch.countDown(); // [What] 生产者完成
                logBus.info("[THREAD] 生产者" + producerId + " 完成所有生产任务");
            }, "生产者-" + producerId).start();
        }

        // 创建消费者线程
        final int TOTAL_TO_CONSUME = producers * TOTAL_ITEMS; // [What] 总消费量等于总生产量
        for (int i = 0; i < consumers; i++) {
            final int consumerId = i + 1;
            new Thread(() -> {
                // [What] 消费者持续消费，直到消费完所有数据
                while (consumed.get() < TOTAL_TO_CONSUME) {
                    logBus.info("[THREAD] 消费者" + consumerId + " 尝试获取锁");
                    synchronized (buffer) {
                        while (buffer.isEmpty() && consumed.get() < TOTAL_TO_CONSUME) {
                            try {
                                logBus.warn("[THREAD] 消费者" + consumerId + " 缓冲区空，等待生产者生产");
                                buffer.wait(); // [What] 缓冲区空，等待生产者 notify
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        if (!buffer.isEmpty()) {
                            int item = buffer.removeFirst(); // [What] 消费缓冲区头部数据
                            consumed.incrementAndGet();
                            logBus.info("[THREAD] 消费者" + consumerId + " 消费了 item=" + item + "，缓冲区大小=" + buffer.size());
                            buffer.notifyAll(); // [What] 通知生产者"缓冲区有空间了"
                        }
                    }
                }
                latch.countDown();
                logBus.info("[THREAD] 消费者" + consumerId + " 完成任务");
            }, "消费者-" + consumerId).start();
        }

        // [What] 等待所有线程完成，最多等 30 秒
        boolean done = latch.await(30, TimeUnit.SECONDS);

        logBus.info("[THREAD] 总生产=" + produced.get() + "，总消费=" + consumed.get() + "，完成=" + done);
        logBus.principle("[THREAD][原理] wait/notify 实现了线程间的条件同步：\n" +
                "  生产者满时 wait → 消费者消费后 notifyAll → 生产者继续\n" +
                "  消费者空时 wait → 生产者生产后 notifyAll → 消费者继续");
        logs.add("生产者-消费者演示完成");

        return TestResult.builder()
                .testName("生产者-消费者（wait/notify）")
                .success(done && produced.get() == consumed.get())
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(producers + consumers)
                .metrics(Map.of(
                        "produced", produced.get(),
                        "consumed", consumed.get(),
                        "bufferCapacity", BUFFER_CAPACITY))
                .logs(logs)
                .principle("wait/notify 线程通信三要素：\n" +
                        "1. 必须在 synchronized 块内调用（持有对象锁）\n" +
                        "2. wait() 释放锁并等待，notify() 唤醒一个等待线程\n" +
                        "3. 用 while 而非 if 检查条件（防虚假唤醒）")
                .conclusion("⚠️ wait() 和 sleep() 的核心区别：wait() 释放锁，sleep() 不释放锁！\n" +
                        "⚠️ notify() 只唤醒一个线程，可能唤醒错误线程，实践中优先用 notifyAll()\n" +
                        "⚠️ 必须用 while 而非 if 检查等待条件，防止虚假唤醒（JVM规范允许自发唤醒）\n" +
                        "✅ 现代替代：BlockingQueue 内部已封装了 wait/notify，推荐直接用")
                .build();
    }

    // ==================== 5. ThreadLocal ====================

    /**
     * 【演示】ThreadLocal：线程本地变量
     *
     * 解决问题：多线程共享对象时如何实现线程隔离？（每个线程有自己独立的副本）
     *
     * 典型场景：
     *   - 存储用户登录信息（每个请求线程存自己的用户）
     *   - 数据库连接（每个线程持有自己的 Connection）
     *   - 日期格式化（SimpleDateFormat 非线程安全，用 ThreadLocal 隔离）
     *
     * ⚠️ 内存泄漏警告：ThreadLocal 使用弱引用，但 value 是强引用
     *   线程池中的线程长期存活，不调用 remove() 会导致 value 无法 GC
     */
    public TestResult demonstrateThreadLocal() throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD] ========== 开始演示 ThreadLocal ==========");

        // [What] ThreadLocal 为每个线程创建独立的变量副本
        // [Why] 不是加锁，而是空间换时间：每个线程有自己的副本，互不干扰
        ThreadLocal<String> userContext = new ThreadLocal<>();

        // [What] InheritableThreadLocal：子线程可以继承父线程的值
        ThreadLocal<Integer> threadId = new ThreadLocal<>();

        CountDownLatch latch = new CountDownLatch(3);

        // 模拟3个并发的HTTP请求线程，每个线程有自己的用户信息
        String[] users = {"用户A", "用户B", "用户C"};
        for (int i = 0; i < 3; i++) {
            final String user = users[i];
            final int id = i + 1;
            new Thread(() -> {
                try {
                    // [What] set() 将值存入当前线程的 ThreadLocalMap
                    userContext.set(user);   // 每个线程设置自己的用户
                    threadId.set(id);        // 每个线程设置自己的ID

                    // [What] 模拟业务处理过程中随时获取用户信息
                    Thread.sleep(50 + (long)(Math.random() * 100));

                    // [What] get() 只能获取当前线程设置的值，不会拿到其他线程的值
                    String currentUser = userContext.get();
                    logBus.info("[THREAD] 线程=" + Thread.currentThread().getName() +
                            " 获取到用户=" + currentUser + "（期望=" + user + "，匹配=" + user.equals(currentUser) + "）");

                    // ⚠️ 重点！线程池场景必须 remove()，否则内存泄漏
                    // [Why] ThreadLocalMap 的 key 是弱引用（ThreadLocal对象），value 是强引用
                    //       ThreadLocal 被GC后，key=null 但 value 还在，无法被回收
                    userContext.remove();  // [What] 使用完必须清理，防止内存泄漏
                    threadId.remove();

                    logBus.info("[THREAD] 线程=" + Thread.currentThread().getName() + " 已调用 remove() 清理 ThreadLocal");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    latch.countDown();
                }
            }, "请求线程-" + id).start();
        }

        latch.await(10, TimeUnit.SECONDS);

        logBus.principle("[THREAD][原理] ThreadLocal 的实现：\n" +
                "  每个 Thread 对象内部有一个 ThreadLocalMap\n" +
                "  ThreadLocal.set(v) 把 (this -> v) 存入当前线程的 Map\n" +
                "  ThreadLocal.get() 从当前线程的 Map 中取值\n" +
                "  线程间完全隔离，不需要加锁");
        logs.add("ThreadLocal演示完成");

        return TestResult.builder()
                .testName("ThreadLocal 线程本地变量")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(3)
                .logs(logs)
                .principle("ThreadLocal 不是共享变量，而是每个线程独有的变量副本\n" +
                        "内部实现：Thread → ThreadLocalMap → {ThreadLocal: value}\n" +
                        "get()/set() 操作的是当前线程自己的 Map，线程间完全隔离")
                .conclusion("⚠️ 内存泄漏！线程池中必须在 finally 块调用 remove()，否则线程复用时旧数据残留\n" +
                        "⚠️ ThreadLocal 不能解决多线程数据共享问题，它是线程隔离，不是线程共享\n" +
                        "✅ 最佳实践：ThreadLocal 配合 try-finally 确保 remove() 被调用\n" +
                        "✅ 典型应用：Spring 的 RequestContextHolder、事务管理的 Connection 绑定")
                .build();
    }
}
