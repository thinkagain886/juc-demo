package com.lab.concurrency.service.pool;

import com.lab.concurrency.infrastructure.LogEventBus;
import com.lab.concurrency.model.TestResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
/**
 * 线程池演示 Service
 *
 * 学习目标：掌握线程池的核心参数、四种内置类型、拒绝策略、异步编排
 *
 * 模块前缀：[THREAD_POOL]
 *
 * 为什么需要线程池？（痛点）
 *   - 每次 new Thread() 需要创建/销毁操作系统线程，开销大（约 1MB 栈内存）
 *   - 无限制创建线程会导致 OOM（OutOfMemoryError）
 *   - 线程池：复用已有线程，控制并发数量，提供任务队列缓冲
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PoolService {

    private final LogEventBus logBus;

    // ==================== 1. 四种内置线程池 ====================

    /**
     * 【演示】四种内置线程池对比
     *
     * 解决问题：JDK 提供了哪些开箱即用的线程池？各适合什么场景？
     *
     * 结论先看：
     *   - FixedThreadPool：固定大小，适合 CPU 密集型任务（避免线程切换开销）
     *   - CachedThreadPool：可伸缩，适合大量短任务（空闲线程自动回收）
     *   - SingleThreadExecutor：单线程顺序执行，适合需要严格顺序的场景
     *   - ScheduledThreadPool：定时/周期执行，适合定时任务
     *
     * @param type  线程池类型：fixed/cached/single/scheduled
     * @param tasks 提交的任务数
     * @param delayMs 每个任务的模拟耗时（毫秒）
     *
     * ⚠️ 注意：Executors 工厂方法有隐患！
     *   FixedThreadPool/SingleThread 用无界队列，任务堆积可能 OOM
     *   CachedThreadPool 无限创建线程，也可能 OOM
     *   生产环境推荐使用 ThreadPoolExecutor 明确指定所有参数
     */
    public TestResult demonstrateBuiltinPool(String type, int tasks, int delayMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD_POOL] ========== 演示内置线程池：" + type + "，任务数=" + tasks + " ==========");

        ExecutorService executor; // [What] ExecutorService 是线程池的顶层接口

        // [What] 根据类型创建对应的线程池
        executor = switch (type.toLowerCase()) {
            case "fixed" -> {
                logBus.info("[THREAD_POOL] 创建 FixedThreadPool(4)，核心线程=4，最大线程=4，队列=无界LinkedBlockingQueue");
                yield Executors.newFixedThreadPool(4);
            }
            case "cached" -> {
                logBus.info("[THREAD_POOL] 创建 CachedThreadPool，核心线程=0，最大线程=Integer.MAX_VALUE，队列=SynchronousQueue");
                yield Executors.newCachedThreadPool();
            }
            case "single" -> {
                logBus.info("[THREAD_POOL] 创建 SingleThreadExecutor，单线程顺序执行，队列=无界LinkedBlockingQueue");
                yield Executors.newSingleThreadExecutor();
            }
            case "scheduled" -> {
                logBus.info("[THREAD_POOL] 创建 ScheduledThreadPool(4)，支持定时和周期任务");
                yield Executors.newScheduledThreadPool(4);
            }
            default -> throw new IllegalArgumentException("未知类型: " + type);
        };

        // [What] 提交任务并统计执行情况
        AtomicInteger completed = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(tasks);
        Set<String> threadNames = Collections.synchronizedSet(new HashSet<>()); // 记录使用了哪些线程

        long submitStart = System.currentTimeMillis();
        for (int i = 0; i < tasks; i++) {
            final int taskId = i + 1;
            if ("scheduled".equals(type.toLowerCase())) {
                // [What] ScheduledThreadPool 特殊：支持延迟执行
                ((ScheduledExecutorService) executor).schedule(() -> {
                    executeTask(taskId, delayMs, completed, threadNames, latch);
                }, taskId * 10L, TimeUnit.MILLISECONDS); // 每个任务延迟 10ms*id 执行
            } else {
                executor.submit(() -> executeTask(taskId, delayMs, completed, threadNames, latch));
            }
        }
        logBus.info("[THREAD_POOL] 所有 " + tasks + " 个任务已提交，耗时=" + (System.currentTimeMillis() - submitStart) + "ms");

        boolean done = latch.await(30, TimeUnit.SECONDS);
        executor.shutdown(); // [What] 停止接受新任务，等待已提交任务执行完毕
        executor.awaitTermination(5, TimeUnit.SECONDS); // [What] 最多等 5 秒让任务收尾

        long totalTime = System.currentTimeMillis() - startTime;
        logBus.info("[THREAD_POOL] 完成！实际使用线程数=" + threadNames.size() + "，总耗时=" + totalTime + "ms");
        logBus.principle("[THREAD_POOL][原理] 线程复用原理：线程执行完任务后回到线程池等待，而非销毁，下次直接复用");
        logs.add("内置线程池演示完成");

        return TestResult.builder()
                .testName("内置线程池 - " + type)
                .success(done)
                .durationMs(totalTime)
                .threadCount(threadNames.size())
                .metrics(Map.of(
                        "taskCount", tasks,
                        "completedCount", completed.get(),
                        "distinctThreads", threadNames.size(),
                        "poolType", type))
                .logs(logs)
                .principle(getBuiltinPoolPrinciple(type))
                .conclusion("⚠️ Executors 工厂方法有 OOM 风险，阿里巴巴规范禁止使用！\n" +
                        "⚠️ FixedThreadPool/Single 的无界队列：任务堆积时内存溢出\n" +
                        "⚠️ CachedThreadPool 的无限线程：突发流量下线程数爆炸\n" +
                        "✅ 生产环境：手动创建 ThreadPoolExecutor，明确所有参数")
                .build();
    }

    /** 辅助方法：执行单个任务 */
    private void executeTask(int taskId, int delayMs, AtomicInteger completed,
                             Set<String> threadNames, CountDownLatch latch) {
        String threadName = Thread.currentThread().getName(); // [What] 获取执行此任务的线程名
        threadNames.add(threadName); // [What] 记录线程名，统计线程复用情况
        logBus.info("[THREAD_POOL] 任务-" + taskId + " 开始执行，线程=" + threadName);
        try {
            Thread.sleep(delayMs); // [What] 模拟任务耗时
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int done = completed.incrementAndGet(); // [What] 原子递增完成数
        logBus.info("[THREAD_POOL] 任务-" + taskId + " 完成，进度=" + done);
        latch.countDown(); // [What] 通知 CountDownLatch 一个任务完成
    }

    private String getBuiltinPoolPrinciple(String type) {
        return switch (type.toLowerCase()) {
            case "fixed" -> "FixedThreadPool：核心=最大=N，LinkedBlockingQueue无界队列\n适合CPU密集型：线程数=CPU核数+1";
            case "cached" -> "CachedThreadPool：核心=0，最大=MAX，SynchronousQueue\n适合大量短任务，60秒空闲回收";
            case "single" -> "SingleThreadExecutor：单线程串行执行，任务顺序有保证\n适合需要严格顺序的场景";
            case "scheduled" -> "ScheduledThreadPool：支持 delay 和 period，DelayedWorkQueue\n适合定时任务，如心跳检测、缓存刷新";
            default -> "";
        };
    }

    // ==================== 1.5 execute vs submit vs Future ====================

    /**
     * 【演示】execute() / submit() / Callable / Future 的区别
     *
     * 解决问题：提交任务后如何拿到返回值？异常怎么处理？
     *
     * 四个核心概念：
     *   execute(Runnable)  ：只管提交，无返回值，任务内异常会直接抛出并打印堆栈（静默吞掉对调用方）
     *   submit(Runnable)   ：返回 Future<?>，可判断完成/取消，但 get() 拿不到值（永远是 null）
     *   submit(Callable<T>)：返回 Future<T>，可通过 get() 拿到任务返回值
     *   Future.get()       ：阻塞等待结果，任务内异常会被包装成 ExecutionException 重新抛出
     *
     * 关键区别：
     *   execute 的异常：由线程的 UncaughtExceptionHandler 处理，调用方感知不到
     *   submit  的异常：被"吞"进 Future，必须调用 future.get() 才会以 ExecutionException 抛出
     *   ⚠️ 常见 Bug：用 submit 提交任务后不调用 get()，任务抛了异常但调用方永远不知道！
     */
    public TestResult demonstrateSubmit() throws Exception {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(3);

        logBus.info("[SUBMIT] ========== 演示 execute / submit / Callable / Future ==========");

        // ---------- 场景1：execute(Runnable) ----------
        logBus.info("[SUBMIT] 场景1：execute(Runnable) - 无返回值，异常由线程自身处理");
        executor.execute(() -> {
            // [What] Runnable.run() 没有返回值，无法向调用方传递结果
            logBus.info("[SUBMIT] execute 任务执行中，线程=" + Thread.currentThread().getName());
            sleep(50);
            logBus.info("[SUBMIT] execute 任务完成，但调用方无法感知完成时机");
        });

        // ---------- 场景2：execute 的异常处理 ----------
        logBus.warn("[SUBMIT] 场景2：execute 任务内抛异常 → 调用方感知不到（异常被 UncaughtExceptionHandler 处理）");
        executor.execute(() -> {
            sleep(50);
            logBus.warn("[SUBMIT] execute 任务即将抛异常...");
            throw new RuntimeException("execute 内部异常（调用方拿不到！）");
            // [What] 这个异常会被 Thread.UncaughtExceptionHandler 捕获并打印，但不会传播给调用方
        });

        // ---------- 场景3：submit(Runnable) ----------
        logBus.info("[SUBMIT] 场景3：submit(Runnable) - 返回 Future<?>，可判断完成，get() 返回 null");
        Future<?> runnableFuture = executor.submit(() -> {
            sleep(80);
            logBus.info("[SUBMIT] submit(Runnable) 任务完成");
        });
        // [What] get() 阻塞等待任务完成，Runnable 的 get() 返回 null，但能判断完成时机
        runnableFuture.get(5, TimeUnit.SECONDS);
        logBus.info("[SUBMIT] submit(Runnable).get() 返回：" + null + "（Runnable 没有返回值，固定是 null）");

        // ---------- 场景4：submit(Callable) ----------
        logBus.info("[SUBMIT] 场景4：submit(Callable<T>) - 有返回值，get() 可拿到结果");
        Future<String> callableFuture = executor.submit(() -> {
            // [What] Callable 与 Runnable 的唯一区别：call() 可以有返回值且可以抛受检异常
            sleep(100);
            String result = "订单号=ORD-" + System.currentTimeMillis();
            logBus.info("[SUBMIT] Callable 任务完成，返回=" + result);
            return result; // [What] 返回值存进 Future，调用方通过 get() 取
        });
        // [What] get(timeout) 带超时的阻塞：防止永久等待，超时抛 TimeoutException
        String orderNo = callableFuture.get(5, TimeUnit.SECONDS);
        logBus.info("[SUBMIT] 主线程拿到 Callable 返回值：" + orderNo);

        // ---------- 场景5：submit 的异常捕获 ----------
        logBus.warn("[SUBMIT] 场景5：submit 任务抛异常 → 异常被封装进 Future，必须 get() 才能感知");
        Future<String> failFuture = executor.submit((Callable<String>) () -> {
            sleep(50);
            logBus.warn("[SUBMIT] submit Callable 即将抛异常...");
            throw new RuntimeException("Callable 内部异常");
            // [What] 异常不会立即抛出，而是被封装进 Future 内部
        });
        try {
            failFuture.get(5, TimeUnit.SECONDS); // [What] 这里才会把异常"解封"出来
        } catch (ExecutionException e) {
            // [What] ExecutionException.getCause() 才是真正的业务异常
            logBus.error("[SUBMIT] 捕获到 ExecutionException，原始异常=" + e.getCause().getMessage());
            logBus.warn("[SUBMIT] ⚠️ 常见 Bug：如果不调用 get()，这个异常会被永久吞掉，调用方毫不知情！");
        }

        // ---------- 场景6：Future 的其他方法 ----------
        logBus.info("[SUBMIT] 场景6：Future API - isDone / isCancelled / cancel");
        Future<Integer> longTask = executor.submit(() -> {
            sleep(5000); // 故意很慢
            return 42;
        });
        sleep(50);
        logBus.info("[SUBMIT] longTask.isDone()=" + longTask.isDone()
                + "，isCancelled=" + longTask.isCancelled());
        boolean cancelled = longTask.cancel(true); // [What] 尝试取消任务（true=中断正在执行的线程）
        logBus.info("[SUBMIT] cancel(true) 结果=" + cancelled
                + "，isCancelled=" + longTask.isCancelled());

        executor.shutdown();
        executor.awaitTermination(3, TimeUnit.SECONDS);

        logBus.principle("[SUBMIT][原理] Future 本质是一个「占位符」：\n" +
                "  submit() 立即返回 Future（此时任务可能还没完成）\n" +
                "  get() 阻塞直到任务完成，并取出结果或重新抛出异常\n" +
                "  异常路径：任务异常 → 包装成 ExecutionException → get() 时解包抛出");

        logs.add("execute/submit/Future 演示完成");
        return TestResult.builder()
                .testName("execute / submit / Future 对比")
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(3)
                .metrics(Map.of("scenarios", 6))
                .logs(logs)
                .principle("execute vs submit：\n" +
                        "execute(Runnable)   无返回值，异常由 UncaughtExceptionHandler 处理\n" +
                        "submit(Runnable)    返回 Future<?>，get() 返回 null，异常封装进 Future\n" +
                        "submit(Callable<T>) 返回 Future<T>，get() 拿到返回值，异常封装进 Future\n" +
                        "Future.get(timeout) 带超时等待，防止永久阻塞")
                .conclusion("⚠️ submit 异常「静默」封装进 Future：不 get() 就永远不知道任务失败了！\n" +
                        "⚠️ execute 异常：线程死亡，UncaughtExceptionHandler 打印但不传播给调用方\n" +
                        "✅ 有返回值需求：一律用 submit(Callable)，及时调用 get() 或设置超时\n" +
                        "✅ 不关心返回值但要感知异常：submit() 后保存 Future，用 future.get() 检查")
                .build();
    }

    // ==================== 2. 自定义 ThreadPoolExecutor ====================

    /**
     * 【演示】自定义 ThreadPoolExecutor 七大参数 + 四种拒绝策略
     *
     * 解决问题：如何按需定制线程池？任务超出处理能力时如何处理？
     *
     * ThreadPoolExecutor 七大参数：
     *   corePoolSize    核心线程数（常驻，不会被销毁）
     *                     经验公式：
     *                       CPU 密集型任务：核心数 + 1（充分利用 CPU，+1 应对偶发暂停）
     *                       IO 密集型任务 ：核心数 × 2（线程大部分时间在等待 IO，可以多开）
     *                       混合型任务    ：核心数 × (1 + 平均等待时间 / 平均计算时间)
     *                     获取 CPU 核心数：Runtime.getRuntime().availableProcessors()
     *   maximumPoolSize 最大线程数（队列满后才扩充）
     *                     通常设为 corePoolSize 的 2～4 倍，应对突发流量
     *                     不宜过大：线程切换有成本，过多线程反而降低吞吐量
     *   keepAliveTime   非核心线程空闲存活时间
     *                     一般设 30～60 秒，避免频繁创建/销毁线程
     *   unit            时间单位
     *   workQueue       任务等待队列
     *                     常用实现：
     *                       LinkedBlockingQueue   无界队列（默认 Integer.MAX_VALUE），队列永远不满 → 非核心线程永远不会被创建
     *                       ArrayBlockingQueue    有界队列，队列满后才扩充非核心线程，推荐生产使用
     *                       SynchronousQueue      不存储任务，每次提交都要有线程立即接收，否则直接扩充线程
     *                       PriorityBlockingQueue 优先级队列，按任务优先级排序消费
     *                     队列容量经验公式：
     *                       queueSize = corePoolSize × 单任务耗时(ms) × 可接受最大堆积时间(ms) / 1000
     *                       例：4 核心线程，每任务 100ms，可接受堆积 2 秒 → 4 × 100 × 2000/1000 = 800
     *                       生产环境避免使用无界队列，OOM 风险极高
     *   threadFactory   线程工厂（可自定义线程名）
     *   handler         拒绝策略（队列满且达到最大线程数时触发）
     *                     四种内置实现：
     *                       AbortPolicy          直接抛 RejectedExecutionException（默认策略）
     *                       CallerRunsPolicy     由提交任务的调用方线程自己执行，起到降速反压效果
     *                       DiscardPolicy        静默丢弃新任务，不抛异常
     *                       DiscardOldestPolicy  丢弃队列头（最老的等待任务），然后重新提交当前任务
     *
     * 任务处理流程（重要！）：
     *   提交任务
     *     → 核心线程未满？→ 创建核心线程执行
     *     → 核心线程已满？→ 队列未满？→ 入队等待
     *     → 队列已满？→ 未达最大线程？→ 创建非核心线程执行
     *     → 已达最大线程？→ 触发拒绝策略
     *
     * 【补充】核心 vs 非核心线程的"消费"行为：
     *   运行期间所有线程（不管核心还是非核心）都平等地从队列竞争消费任务，没有优先级之分。
     *   区别仅在空闲时的生命周期：非核心线程空闲超过 keepAliveTime 会被销毁；核心线程默认常驻。
     *   即：队列没满时，已存在的非核心线程也会正常消费队列里的任务，不会闲置。
     */
    public TestResult demonstrateCustomPool(int coreSize, int maxSize, int queueSize,
                                             String rejectPolicy, int taskCount) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD_POOL] ========== 自定义线程池，core=" + coreSize +
                "，max=" + maxSize + "，queue=" + queueSize + "，policy=" + rejectPolicy + " ==========");

        // [What] 原子计数器：rejectedCount 仅统计真正被丢弃/抛异常的任务
        //        callerRunsCount 单独统计 CallerRunsPolicy 转交给调用者执行的任务（任务未丢失，不算拒绝）
        AtomicInteger rejectedCount = new AtomicInteger(0);
        AtomicInteger callerRunsCount = new AtomicInteger(0);
        AtomicInteger completedCount = new AtomicInteger(0);

        // [What] 根据参数选择拒绝策略
        RejectedExecutionHandler handler = createRejectedHandler(rejectPolicy, rejectedCount, callerRunsCount, logBus);

        // [What] 自定义线程工厂，给线程起有意义的名字，便于日志排查
        ThreadFactory threadFactory = r -> {
            Thread t = new Thread(r);
            t.setName("custom-pool-" + t.getId()); // [What] 自定义线程名
            return t;
        };

        // [What] 有界阻塞队列，队列满后触发线程扩容或拒绝策略
        BlockingQueue<Runnable> queue = new ArrayBlockingQueue<>(queueSize);

        // [What] 创建自定义线程池，明确指定所有7个参数
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                coreSize,               // 核心线程数
                maxSize,                // 最大线程数
                60L,                    // 非核心线程空闲60秒后销毁
                TimeUnit.SECONDS,       // 时间单位
                queue,                  // 等待队列
                threadFactory,          // 线程工厂
                handler                 // 拒绝策略
        );

        CountDownLatch latch = new CountDownLatch(taskCount);

        // [What] 提交任务，故意超出处理能力，触发拒绝策略
        for (int i = 0; i < taskCount; i++) {
            final int taskId = i + 1;
            try {
                executor.submit(() -> {
                    String name = Thread.currentThread().getName();
                    logBus.info("[THREAD_POOL] 任务-" + taskId + " 由线程 " + name + " 执行");
                    try {
                        Thread.sleep(100); // [What] 模拟任务耗时，让队列积压
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    completedCount.incrementAndGet();
                    latch.countDown();
                    logBus.info("[THREAD_POOL] 任务-" + taskId + " 完成，当前队列大小=" + queue.size());
                });

                // [What] 每提交5个任务打印一次线程池状态快照
                if (taskId % 5 == 0) {
                    logBus.info("[THREAD_POOL] 状态快照 → 活跃线程=" + executor.getActiveCount() +
                            "，队列=" + executor.getQueue().size() +
                            "，已完成=" + executor.getCompletedTaskCount());
                }
            } catch (RejectedExecutionException e) {
                // [What] AbortPolicy 会抛此异常（其他策略不会抛）
                rejectedCount.incrementAndGet();
                latch.countDown(); // [What] 被拒绝的任务也要 countDown，否则主线程永久等待
                logBus.error("[THREAD_POOL] 任务-" + taskId + " 被拒绝（AbortPolicy 抛出异常）");
            }
        }

        boolean done = latch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        logBus.info("[THREAD_POOL] 完成！已完成=" + completedCount.get()
                + "，被拒绝=" + rejectedCount.get()
                + "，调用者代跑=" + callerRunsCount.get());
        logBus.principle("[THREAD_POOL][原理] 任务处理流程：\n" +
                "  1. 线程数 < coreSize  → 新建核心线程\n" +
                "  2. 线程数 >= coreSize → 任务入队列\n" +
                "  3. 队列已满           → 新建非核心线程（直到 maxSize）\n" +
                "  4. 队列满 + 达 maxSize → 触发拒绝策略");
        logs.add("自定义线程池演示完成");

        return TestResult.builder()
                .testName("自定义 ThreadPoolExecutor - " + rejectPolicy)
                .success(done)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(maxSize)
                .metrics(Map.of(
                        "taskCount", taskCount,
                        "completedCount", completedCount.get(),
                        "rejectedCount", rejectedCount.get(),
                        "callerRunsCount", callerRunsCount.get(),
                        "coreSize", coreSize,
                        "maxSize", maxSize,
                        "queueSize", queueSize))
                .logs(logs)
                .principle("四种拒绝策略：\n" +
                        "AbortPolicy（默认）：抛 RejectedExecutionException\n" +
                        "CallerRunsPolicy：由提交任务的线程自己执行（降级，不丢任务）\n" +
                        "DiscardPolicy：静默丢弃，不通知（危险！）\n" +
                        "DiscardOldestPolicy：丢弃队列头部最老的任务，重新提交")
                .conclusion("⚠️ 队列满 + 达到最大线程才触发拒绝，不是队列满就拒绝！很多人误解这个顺序\n" +
                        "⚠️ DiscardPolicy 静默丢弃，问题难以发现，生产环境谨慎使用\n" +
                        "✅ 推荐：CallerRunsPolicy 提供自然的背压机制，任务不丢失且能限流\n" +
                        "📌 注意：CallerRunsPolicy 中由调用者执行的任务不算「拒绝」，任务零丢失，统计时需区分！")
                .build();
    }

    /**
     * 创建拒绝策略处理器
     *
     * @param rejectedCount    真正被丢弃/拒绝的任务计数（AbortPolicy / DiscardPolicy / DiscardOldestPolicy）
     * @param callerRunsCount  转交调用者执行的任务计数（CallerRunsPolicy）
     *                         注意：CallerRunsPolicy 任务并未丢失，不应计入 rejectedCount！
     */
    private RejectedExecutionHandler createRejectedHandler(String policy,
                                                           AtomicInteger rejectedCount,
                                                           AtomicInteger callerRunsCount,
                                                           LogEventBus bus) {
        return switch (policy.toLowerCase()) {
            case "abortpolicy" -> new ThreadPoolExecutor.AbortPolicy(); // 默认，抛异常，由外层 catch 计数
            case "callerrunspolicy" -> (r, executor) -> {
                // [What] 任务由提交线程自己执行，任务零丢失，计入 callerRunsCount 而非 rejectedCount
                callerRunsCount.incrementAndGet();
                bus.warn("[THREAD_POOL] CallerRunsPolicy 触发！任务转交给提交线程 ["
                        + Thread.currentThread().getName() + "] 直接执行（任务未丢失）");
                r.run();
            };
            case "discardpolicy" -> (r, executor) -> {
                // [What] 任务被彻底丢弃，计入 rejectedCount
                rejectedCount.incrementAndGet();
                bus.error("[THREAD_POOL] DiscardPolicy 触发！任务被静默丢弃，无任何通知");
            };
            case "discardoldestpolicy" -> new ThreadPoolExecutor.DiscardOldestPolicy(); // 丢弃最老任务
            default -> new ThreadPoolExecutor.AbortPolicy();
        };
    }

    // ==================== 3. CompletableFuture 异步编排 ====================

    /**
     * 【演示】CompletableFuture 异步编排
     *
     * 解决问题：如何优雅地组合多个异步任务，避免"回调地狱"？
     *
     * 结论先看：
     *   - thenApply：上一步结果作为输入，转换后传给下一步（有返回值）
     *   - thenAccept：消费上一步结果，不返回值
     *   - thenCombine：合并两个独立异步结果
     *   - allOf：等待所有任务完成
     *   - anyOf：等待任意一个任务完成（最快的那个）
     *
     * @param scenario 场景：chain / combine / all / any / exception / compose / order
     */
    public TestResult demonstrateCompletableFuture(String scenario) throws Exception {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD_POOL] ========== CompletableFuture 演示：" + scenario + " ==========");

        // [What] 使用自定义线程池，避免 ForkJoinPool.commonPool 被占满
        ExecutorService executor = Executors.newFixedThreadPool(4);

        Object result;
        try {
            result = switch (scenario.toLowerCase()) {
                case "chain" -> demonstrateChain(executor);
                case "combine" -> demonstrateCombine(executor);
                case "all" -> demonstrateAllOf(executor);
                case "any" -> demonstrateAnyOf(executor);
                case "exception" -> demonstrateException(executor);
                case "compose" -> demonstrateCompose(executor);
                case "order" -> demonstrateOrderFlow(executor);
                default -> throw new IllegalArgumentException("未知场景: " + scenario);
            };
        } finally {
            executor.shutdown(); // [What] 无论成功失败，都要关闭线程池
        }

        logBus.principle("[THREAD_POOL][原理] CompletableFuture 是 Future 的升级版：\n" +
                "  Future：只能阻塞等待，没有回调\n" +
                "  CompletableFuture：链式回调，组合多个异步任务，异常处理更优雅");
        logs.add("CompletableFuture 演示完成");

        return TestResult.builder()
                .testName("CompletableFuture - " + scenario)
                .success(true)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(4)
                .metrics(Map.of("scenario", scenario, "result", String.valueOf(result)))
                .logs(logs)
                .principle("CompletableFuture 链式编排：\n" +
                        "thenApply(fn)：转换结果（同步）\n" +
                        "thenApplyAsync(fn)：转换结果（异步，提交到线程池）\n" +
                        "thenCombine(cf, fn)：合并两个CF的结果\n" +
                        "allOf(cf...)：等待全部完成\n" +
                        "anyOf(cf...)：等待最快的一个")
                .conclusion("⚠️ thenApply 和 thenApplyAsync 的区别：前者在上一步线程执行，后者提交到线程池\n" +
                        "⚠️ 不指定 Executor 时默认用 ForkJoinPool.commonPool，与其他任务共用，可能互相影响\n" +
                        "✅ 生产环境：为 CompletableFuture 指定专属线程池，隔离不同业务")
                .build();
    }

    private String demonstrateChain(ExecutorService executor) throws Exception {
        logBus.info("[THREAD_POOL] 演示链式调用：查询用户→查询订单→计算总额");
        // [What] 模拟：异步查用户 → 用用户ID查订单 → 计算订单总额
        CompletableFuture<Integer> result = CompletableFuture
                .supplyAsync(() -> { // [What] supplyAsync 提交异步任务，有返回值
                    logBus.info("[THREAD_POOL] 步骤1：查询用户，线程=" + Thread.currentThread().getName());
                    sleep(100); return 1001; // userId
                }, executor)
                .thenApplyAsync(userId -> { // [What] 拿上一步的 userId，异步查订单
                    logBus.info("[THREAD_POOL] 步骤2：查询用户" + userId + "的订单，线程=" + Thread.currentThread().getName());
                    sleep(100); return userId * 3; // orderCount
                }, executor)
                .thenApplyAsync(orderCount -> { // [What] 拿订单数，计算总额
                    logBus.info("[THREAD_POOL] 步骤3：计算" + orderCount + "个订单总额，线程=" + Thread.currentThread().getName());
                    sleep(100); return orderCount * 100; // totalAmount
                }, executor);

        Integer totalAmount = result.get(10, TimeUnit.SECONDS); // [What] 阻塞获取最终结果
        logBus.info("[THREAD_POOL] 链式调用完成，总金额=" + totalAmount);
        return "链式调用结果：总金额=" + totalAmount;
    }

    private String demonstrateCombine(ExecutorService executor) throws Exception {
        logBus.info("[THREAD_POOL] 演示并行合并：同时查商品价格和库存");
        // [What] 两个独立的异步任务并行执行，完成后合并结果
        CompletableFuture<Integer> priceFuture = CompletableFuture.supplyAsync(() -> {
            logBus.info("[THREAD_POOL] 并行查询商品价格...");
            sleep(200); return 299; // 价格
        }, executor);

        CompletableFuture<Integer> stockFuture = CompletableFuture.supplyAsync(() -> {
            logBus.info("[THREAD_POOL] 并行查询库存...");
            sleep(150); return 50; // 库存
        }, executor);

        // [What] thenCombine：等两个都完成后，合并结果
        String result = priceFuture.thenCombine(stockFuture, (price, stock) -> {
            logBus.info("[THREAD_POOL] 合并结果：价格=" + price + "，库存=" + stock);
            return "价格=" + price + "，库存=" + stock;
        }).get(10, TimeUnit.SECONDS);

        return result;
    }

    private String demonstrateAllOf(ExecutorService executor) throws Exception {
        logBus.info("[THREAD_POOL] 演示 allOf：等待所有微服务接口返回");
        // [What] 模拟调用3个微服务，allOf 等全部完成
        List<CompletableFuture<String>> futures = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            final int svcId = i;
            futures.add(CompletableFuture.supplyAsync(() -> {
                sleep(100 * svcId);
                logBus.info("[THREAD_POOL] 微服务-" + svcId + " 返回结果");
                return "svc" + svcId + "结果";
            }, executor));
        }
        // [What] allOf 等待所有 CF 完成（返回 Void，需要手动 join 获取值）
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).get(10, TimeUnit.SECONDS);
        logBus.info("[THREAD_POOL] allOf 完成，所有微服务已响应");
        return "allOf: " + futures.stream().map(f -> { try { return f.get(); } catch (Exception e) { return "err"; } }).toList();
    }

    private String demonstrateAnyOf(ExecutorService executor) throws Exception {
        logBus.info("[THREAD_POOL] 演示 anyOf：多个备用数据源，取最快返回的");
        CompletableFuture<Object> result = CompletableFuture.anyOf(
                CompletableFuture.supplyAsync(() -> { sleep(300); logBus.info("[THREAD_POOL] 数据源A返回"); return "数据源A"; }, executor),
                CompletableFuture.supplyAsync(() -> { sleep(100); logBus.info("[THREAD_POOL] 数据源B返回（最快）"); return "数据源B"; }, executor),
                CompletableFuture.supplyAsync(() -> { sleep(200); logBus.info("[THREAD_POOL] 数据源C返回"); return "数据源C"; }, executor)
        );
        Object fastest = result.get(10, TimeUnit.SECONDS);
        logBus.info("[THREAD_POOL] anyOf 返回最快结果=" + fastest);
        return "anyOf 最快: " + fastest;
    }

    /**
     * 场景5：异常处理 - exceptionally / handle
     *
     * exceptionally(fn)：仅在上一步异常时触发，相当于 catch 块，可提供降级默认值
     * handle(fn)        ：无论上一步成功还是异常都触发，相当于 finally，两个参数(result, ex)
     *
     * 对比：
     *   thenApply  → 只处理正常结果（异常会跳过，继续向后传播）
     *   exceptionally → 只处理异常（正常结果会跳过）
     *   handle     → 正常 + 异常都处理
     */
    private String demonstrateException(ExecutorService executor) throws Exception {
        logBus.info("[CF] 演示异常处理：exceptionally / handle");

        // [What] 模拟一个会失败的异步任务（如调用外部接口超时）
        logBus.info("[CF] 场景A：exceptionally 降级 - 任务失败时返回默认值");
        String result1 = CompletableFuture
                .supplyAsync(() -> {
                    logBus.warn("[CF] 模拟调用外部接口失败...");
                    sleep(50);
                    throw new RuntimeException("外部接口超时");
                    // [What] 这个异常不会直接抛出，而是被 CF 捕获，向下传递
                }, executor)
                .thenApply(data -> {
                    // [What] 上一步抛了异常，这里会被跳过
                    logBus.info("[CF] thenApply：正常时才执行（上步异常则跳过）");
                    return "处理后：" + data;
                })
                .exceptionally(ex -> {
                    // [What] 相当于 catch：只在有异常时触发，ex 是原始异常
                    logBus.warn("[CF] exceptionally 触发！原因=" + ex.getCause().getMessage());
                    return "降级默认值（来自缓存）"; // [What] 返回兜底值，异常被消化
                })
                .get(5, TimeUnit.SECONDS);
        logBus.info("[CF] 最终结果（有降级）=" + result1);

        // [What] handle 同时处理成功和失败两种路径
        logBus.info("[CF] 场景B：handle - 无论成功失败都能拿到，类似 finally");
        String result2 = CompletableFuture
                .supplyAsync(() -> {
                    sleep(50);
                    logBus.info("[CF] 任务成功返回数据");
                    return "真实数据";
                }, executor)
                .handle((data, ex) -> {
                    // [What] data=正常结果(若有)，ex=异常(若有)，两个参数只有一个非null
                    if (ex != null) {
                        logBus.warn("[CF] handle 检测到异常=" + ex.getMessage() + "，使用默认值");
                        return "默认值";
                    }
                    logBus.info("[CF] handle 正常路径，data=" + data);
                    return data + "（handle处理后）";
                })
                .get(5, TimeUnit.SECONDS);
        logBus.info("[CF] handle 结果=" + result2);

        return "exceptionally结果=" + result1 + " | handle结果=" + result2;
    }

    /**
     * 场景6：thenCompose - 链式依赖的异步任务（flatMap）
     *
     * 问题：用 thenApply 嵌套异步任务时会得到 CompletableFuture<CompletableFuture<T>>（双层嵌套）
     * 解法：thenCompose 自动"拍平"，类似 Stream.flatMap，得到 CompletableFuture<T>
     *
     * 类比：
     *   thenApply  ≈ map（同步转换）
     *   thenCompose ≈ flatMap（异步转换，返回新的 CF）
     */
    private String demonstrateCompose(ExecutorService executor) throws Exception {
        logBus.info("[CF] 演示 thenCompose：链式异步依赖（flatMap）");

        // [What] 错误示范：用 thenApply 嵌套异步任务会得到双层 CF
        logBus.warn("[CF] ⚠️ 用 thenApply 嵌套异步会产生 CF<CF<T>>（双层），需要 .get().get() 才能拿到值");
        // [What] 故意演示双层嵌套：thenApply 返回 CF 导致整体类型为 CF<CF<String>>
        //        必须调用两次 get() 才能拿到真正的值，非常丑陋且容易出错
        String nestedResult = CompletableFuture
                .supplyAsync(() -> { sleep(50); return "userId=1001"; }, executor)
                .thenApply(userId ->
                        CompletableFuture.supplyAsync(() -> {
                            sleep(50);
                            return "用户1001的详情";
                        }, executor)
                )
                .get(5, TimeUnit.SECONDS)  // 第一层 get：拿到 CF<String>
                .get(5, TimeUnit.SECONDS); // 第二层 get：才能拿到 String（非常丑陋！）
        logBus.warn("[CF] 双层嵌套结果（需要两次get）=" + nestedResult + "  ← 这就是为什么要用 thenCompose");

        // [What] 正确做法：thenCompose 自动拍平 CF<CF<T>> → CF<T>
        logBus.info("[CF] ✅ thenCompose 正确做法：自动拍平，链式优雅");
        String result = CompletableFuture
                .supplyAsync(() -> {
                    sleep(50);
                    logBus.info("[CF] 步骤1：获取 userId");
                    return "1001";
                }, executor)
                .thenCompose(userId -> {
                    // [What] thenCompose 的 fn 返回 CompletableFuture，会自动拍平
                    logBus.info("[CF] 步骤2：用 userId=" + userId + " 异步查询用户详情");
                    return CompletableFuture.supplyAsync(() -> {
                        sleep(80);
                        logBus.info("[CF] 步骤2 完成，返回用户详情");
                        return "用户" + userId + "详情：{name=张三, vip=true}";
                    }, executor);
                })
                .thenCompose(userDetail -> {
                    // [What] 继续链式：用用户详情再查推荐商品
                    logBus.info("[CF] 步骤3：根据用户详情查推荐商品");
                    return CompletableFuture.supplyAsync(() -> {
                        sleep(60);
                        logBus.info("[CF] 步骤3 完成，返回推荐商品");
                        return userDetail + " | 推荐：[iPhone 16, MacBook Pro]";
                    }, executor);
                })
                .get(10, TimeUnit.SECONDS);

        logBus.info("[CF] thenCompose 链式结果=" + result);
        return result;
    }

    /**
     * 场景7：实战下单流程 - 组合多种 CF API 的综合案例
     *
     * 模拟电商下单：
     *   并行查询「库存服务」和「用户余额」→ 两者都满足后扣减 → 创建订单 → 通知
     */
    private String demonstrateOrderFlow(ExecutorService executor) throws Exception {
        logBus.info("[CF] ========== 实战下单流程：并行查库存+余额 → 扣减 → 建单 → 通知 ==========");
        long t0 = System.currentTimeMillis();

        // [What] 步骤1：并行发起「查库存」和「查余额」两个独立请求（不需要等对方）
        CompletableFuture<Integer> stockFuture = CompletableFuture.supplyAsync(() -> {
            logBus.info("[CF] [库存服务] 查询商品库存...");
            sleep(120); // 模拟 RPC 耗时
            int stock = 10;
            logBus.info("[CF] [库存服务] 返回库存=" + stock);
            return stock;
        }, executor);

        CompletableFuture<Double> balanceFuture = CompletableFuture.supplyAsync(() -> {
            logBus.info("[CF] [账户服务] 查询用户余额...");
            sleep(80); // 账户服务更快
            double balance = 500.0;
            logBus.info("[CF] [账户服务] 返回余额=" + balance);
            return balance;
        }, executor);

        // [What] 步骤2：两者都完成后，校验是否可下单（thenCombine 等两个 CF 都返回再合并）
        CompletableFuture<String> checkFuture = stockFuture.thenCombine(balanceFuture, (stock, balance) -> {
            logBus.info("[CF] 校验：库存=" + stock + "，余额=" + balance);
            double price = 299.0;
            if (stock <= 0) throw new RuntimeException("库存不足");
            if (balance < price) throw new RuntimeException("余额不足");
            logBus.info("[CF] 校验通过，可以下单");
            return "check_passed:price=" + price;
        });

        // [What] 步骤3：校验通过后，用 thenCompose 异步扣减库存+余额
        CompletableFuture<String> deductFuture = checkFuture.thenCompose(checkResult -> {
            logBus.info("[CF] [扣减服务] 开始扣减，checkResult=" + checkResult);
            return CompletableFuture.supplyAsync(() -> {
                sleep(100);
                logBus.info("[CF] [扣减服务] 扣减完成");
                return "deducted";
            }, executor);
        });

        // [What] 步骤4：创建订单
        CompletableFuture<String> orderFuture = deductFuture.thenApply(deducted -> {
            // [What] thenApply 同步转换，不需要新线程（计算很轻）
            String orderId = "ORD-" + System.currentTimeMillis();
            logBus.info("[CF] [订单服务] 创建订单 orderId=" + orderId);
            return orderId;
        });

        // [What] 步骤5：下单成功后，异步发送通知（不阻塞主流程）
        orderFuture.thenAcceptAsync(orderId -> {
            // [What] thenAccept 消费结果但无返回值，适合「通知」这类fire-and-forget操作
            sleep(50);
            logBus.info("[CF] [通知服务] 短信/Push 通知已发送，orderId=" + orderId);
        }, executor);

        // [What] 步骤6：异常兜底 - 下单失败时返回友好提示
        String finalResult = orderFuture
                .exceptionally(ex -> {
                    logBus.error("[CF] 下单失败！原因=" + ex.getCause().getMessage());
                    return "ERROR:下单失败-" + ex.getCause().getMessage();
                })
                .get(10, TimeUnit.SECONDS);

        long elapsed = System.currentTimeMillis() - t0;
        logBus.info("[CF] 下单流程完成！orderId=" + finalResult + "，总耗时=" + elapsed + "ms");
        logBus.info("[CF] 关键收益：库存查询(120ms)+余额查询(80ms) 并行执行，实际等待=max(120,80)=120ms，而非串行200ms");
        return finalResult;
    }

    // ==================== 4. ForkJoin ====================

    /**
     * 【演示】ForkJoin 框架：分治并行计算
     *
     * 解决问题：如何利用多核CPU并行处理大数组计算？
     *
     * 原理：
     *   Fork：将大任务拆分成小任务，递归提交
     *   Join：等待子任务完成，合并结果
     *   工作窃取（Work-Stealing）：空闲线程偷取其他线程队列中的任务，充分利用CPU
     *
     * @param arraySize 数组大小（建议 1000000）
     */
    public TestResult demonstrateForkJoin(int arraySize) throws Exception {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[THREAD_POOL] ========== ForkJoin 演示，数组大小=" + arraySize + " ==========");

        // [What] 创建测试数组，元素为 1~arraySize
        long[] array = new long[arraySize];
        for (int i = 0; i < arraySize; i++) array[i] = i + 1;

        // [What] 单线程顺序求和，作为对比基准
        long seqStart = System.currentTimeMillis();
        long seqSum = 0;
        for (long v : array) seqSum += v;
        long seqTime = System.currentTimeMillis() - seqStart;
        logBus.info("[THREAD_POOL] 单线程顺序求和=" + seqSum + "，耗时=" + seqTime + "ms");

        // [What] ForkJoin 并行求和
        ForkJoinPool pool = ForkJoinPool.commonPool(); // [What] 使用公共 ForkJoinPool，线程数=CPU核数
        long forkStart = System.currentTimeMillis();
        // [What] SumTask 是递归任务：数组大小>阈值则拆分，否则直接计算
        long forkSum = pool.invoke(new SumTask(array, 0, arraySize));
        long forkTime = System.currentTimeMillis() - forkStart;

        logBus.info("[THREAD_POOL] ForkJoin并行求和=" + forkSum + "，耗时=" + forkTime + "ms");
        logBus.info("[THREAD_POOL] 结果一致=" + (seqSum == forkSum) + "，ForkJoin耗时/顺序耗时=" +
                String.format("%.2f", (double)forkTime / seqTime));
        logBus.principle("[THREAD_POOL][原理] ForkJoin 工作窃取：每个线程有自己的双端队列\n" +
                "  空闲线程从其他线程队列的尾部偷任务，避免竞争，充分利用多核");
        logs.add("ForkJoin演示完成");

        return TestResult.builder()
                .testName("ForkJoin 分治并行计算")
                .success(seqSum == forkSum)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(Runtime.getRuntime().availableProcessors())
                .metrics(Map.of(
                        "arraySize", arraySize,
                        "sequentialMs", seqTime,
                        "forkJoinMs", forkTime,
                        "result", forkSum))
                .logs(logs)
                .principle("ForkJoin = 分而治之 + 工作窃取\n" +
                        "RecursiveTask（有返回值）/RecursiveAction（无返回值）\n" +
                        "fork()提交子任务，join()等待结果，compute()执行当前任务")
                .conclusion("⚠️ ForkJoin 适合 CPU 密集型、可分治的任务，不适合 I/O 密集型\n" +
                        "⚠️ 任务拆分阈值（threshold）要合理，太小导致拆分开销大于收益\n" +
                        "✅ Stream.parallel() 底层就是 ForkJoinPool.commonPool()")
                .build();
    }

    /** ForkJoin 求和任务（RecursiveTask 有返回值） */
    static class SumTask extends RecursiveTask<Long> {
        private static final int THRESHOLD = 10000; // [What] 阈值：数组元素数 <= 此值则直接计算，否则拆分
        private final long[] array;
        private final int start, end; // [What] 当前任务负责的数组范围 [start, end)

        SumTask(long[] array, int start, int end) {
            this.array = array;
            this.start = start;
            this.end = end;
        }

        @Override
        protected Long compute() {
            // [What] 如果范围足够小，直接计算（递归终止条件）
            if (end - start <= THRESHOLD) {
                long sum = 0;
                for (int i = start; i < end; i++) sum += array[i]; // 顺序求和
                return sum;
            }
            // [What] 范围太大，一分为二，并行执行
            int mid = (start + end) / 2;
            SumTask left = new SumTask(array, start, mid); // 左半部分
            SumTask right = new SumTask(array, mid, end);  // 右半部分
            left.fork();                    // [What] 异步提交左任务到 ForkJoinPool
            long rightResult = right.compute(); // [What] 当前线程直接执行右任务（不提交）
            long leftResult = left.join();   // [What] 等待左任务完成，获取结果
            return leftResult + rightResult; // [What] 合并两个子结果
        }
    }

    // ==================== 5. 压测 ====================

    /**
     * 【演示】线程池压测：TPS + P50/P95/P99 延迟
     *
     * 解决问题：如何评估线程池的性能？TPS 和延迟分位数如何计算？
     *
     * @param taskCount    并发任务总数
     * @param taskDurationMs 每个任务耗时（毫秒）
     */
    public TestResult stressTest(int taskCount, int taskDurationMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        int poolSize = Runtime.getRuntime().availableProcessors() * 2; // [What] 线程数=CPU核数*2（I/O密集型经验值）
        logBus.info("[THREAD_POOL] ========== 压测开始，任务数=" + taskCount + "，每任务=" + taskDurationMs + "ms，线程池=" + poolSize + " ==========");

        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                poolSize, poolSize, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(taskCount * 2),
                new ThreadPoolExecutor.CallerRunsPolicy());

        // [What] 记录每个任务的响应时间（毫秒），用于计算分位数
        List<Long> responseTimes = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch latch = new CountDownLatch(taskCount);

        // [What] CountDownLatch 控制所有任务同时开始（起跑线对齐，模拟并发峰值）
        CountDownLatch startGun = new CountDownLatch(1);

        // [What] 提交所有任务
        for (int i = 0; i < taskCount; i++) {
            executor.submit(() -> {
                try {
                    startGun.await(); // [What] 等待发令枪，所有线程同时开始
                    long taskStart = System.currentTimeMillis();
                    Thread.sleep(taskDurationMs); // [What] 模拟任务耗时
                    responseTimes.add(System.currentTimeMillis() - taskStart); // [What] 记录响应时间
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    latch.countDown();
                }
            });
        }

        logBus.info("[THREAD_POOL] 所有任务就绪，发令枪触发，并发执行中...");
        startGun.countDown(); // [What] 发令枪：所有等待的线程同时开始执行

        boolean done = latch.await(60, TimeUnit.SECONDS);
        executor.shutdown();

        long totalTime = System.currentTimeMillis() - startTime;

        if (!responseTimes.isEmpty()) {
            // [What] 计算延迟分位数（P50/P95/P99）
            Collections.sort(responseTimes); // [What] 排序后取对应位置
            long p50 = responseTimes.get((int)(responseTimes.size() * 0.50));
            long p95 = responseTimes.get((int)(responseTimes.size() * 0.95));
            long p99 = responseTimes.get((int)(responseTimes.size() * 0.99));
            double tps = taskCount * 1000.0 / totalTime; // [What] TPS = 任务数 / 总耗时(秒)

            logBus.info("[THREAD_POOL] 压测结果 → TPS=" + String.format("%.1f", tps) +
                    "，P50=" + p50 + "ms，P95=" + p95 + "ms，P99=" + p99 + "ms");
            logBus.principle("[THREAD_POOL][原理] P99=99th percentile：99%的请求在此时间内完成\n" +
                    "  P99 比均值更能反映用户体验（少数慢请求对用户影响大）");
            logs.add("压测完成");

            return TestResult.builder()
                    .testName("线程池压测")
                    .success(done)
                    .durationMs(totalTime)
                    .threadCount(poolSize)
                    .metrics(Map.of(
                            "tps", String.format("%.1f", tps),
                            "p50Ms", p50, "p95Ms", p95, "p99Ms", p99,
                            "taskCount", taskCount,
                            "totalTimeMs", totalTime))
                    .logs(logs)
                    .principle("TPS（每秒事务数）= 总任务数 / 总耗时(秒)\n" +
                            "P50（中位数）：50%的请求完成时间\n" +
                            "P95：95%的请求完成时间\n" +
                            "P99：99%的请求完成时间（SLA 常用指标）")
                    .conclusion("⚠️ 线程数不是越多越好，超过CPU核数后线程切换开销反而降低TPS\n" +
                            "⚠️ P99 比平均值更重要，它反映尾部延迟（影响最慢的1%用户）\n" +
                            "✅ I/O密集型线程数经验值：CPU核数 * 2；CPU密集型：CPU核数 + 1")
                    .build();
        }

        return TestResult.builder().testName("压测").success(false).logs(logs).build();
    }

    /** 辅助方法：线程 sleep */
    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
