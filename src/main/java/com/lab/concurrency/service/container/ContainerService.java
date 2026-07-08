package com.lab.concurrency.service.container;

import com.lab.concurrency.infrastructure.LogEventBus;
import com.lab.concurrency.model.TestResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 并发容器演示 Service
 *
 * 学习目标：理解线程安全集合与非线程安全集合的差异，掌握各种并发容器的适用场景
 *
 * 模块前缀：[CONCURRENT_CONTAINER]
 *
 * 痛点：普通集合（HashMap/ArrayList）在多线程下会出现：
 *   - 数据丢失（put/add 非原子）
 *   - 死循环（JDK7 HashMap resize 链表成环）
 *   - ConcurrentModificationException（迭代时被修改）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContainerService {

    private final LogEventBus logBus;

    // ==================== 1. ConcurrentHashMap ====================

    /**
     * 【演示】ConcurrentHashMap vs HashMap：并发安全性对比
     *
     * 痛点（反例）：HashMap 多线程 put 会丢数据，甚至 JDK7 会死循环
     *
     * ConcurrentHashMap 原理（JDK8）：
     *   - 不再用分段锁（JDK7 Segment），改为 Node[] + CAS + synchronized
     *   - put 时：桶为空用 CAS，桶不为空用 synchronized 锁桶头节点
     *   - 读操作：volatile 保证可见性，完全无锁
     *   - 扩容：并发协助扩容，多线程一起迁移数据
     *
     * @param threads    并发线程数
     * @param operations 每个线程操作次数
     */
    public TestResult demonstrateConcurrentHashMap(int threads, int operations) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[CONCURRENT_CONTAINER] ========== ConcurrentHashMap vs HashMap，线程=" + threads + "，操作=" + operations + " ==========");

        // --- 反例：HashMap 多线程 put ---
        logBus.error("[CONCURRENT_CONTAINER] ❌ 反例：HashMap 多线程并发 put");
        Map<Integer, Integer> hashMap = new HashMap<>(); // [What] HashMap，非线程安全
        CountDownLatch unsafeLatch = new CountDownLatch(threads);
        AtomicInteger unsafeOps = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            final int tid = i;
            new Thread(() -> {
                for (int j = 0; j < operations; j++) {
                    int key = tid * operations + j; // [What] 每个线程操作不同的key范围
                    try {
                        hashMap.put(key, key); // ⚠️ 多线程并发put，非线程安全！
                        unsafeOps.incrementAndGet();
                    } catch (Exception e) {
                        // [What] 可能抛 ConcurrentModificationException 或其他异常
                        logBus.error("[CONCURRENT_CONTAINER] HashMap.put 抛出异常：" + e.getClass().getSimpleName() + " - " + e.getMessage());
                    }
                }
                unsafeLatch.countDown();
            }).start();
        }
        unsafeLatch.await(15, TimeUnit.SECONDS);
        int expectedSize = threads * operations; // 期望 key 数量
        logBus.error("[CONCURRENT_CONTAINER] HashMap 期望大小=" + expectedSize + "，实际大小=" + hashMap.size() +
                "，丢失数据=" + (expectedSize - hashMap.size()));
        logBus.principle("[CONCURRENT_CONTAINER][原理] HashMap.put 非原子：\n" +
                "  1.计算hash 2.找桶 3.链表插入/树化\n" +
                "  两线程同时 put 同一个桶，可能互相覆盖，导致数据丢失");

        // --- 正例：ConcurrentHashMap ---
        logBus.info("[CONCURRENT_CONTAINER] ✅ 正例：ConcurrentHashMap 并发 put");
        ConcurrentHashMap<Integer, Integer> concMap = new ConcurrentHashMap<>();
        CountDownLatch safeLatch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int tid = i;
            new Thread(() -> {
                for (int j = 0; j < operations; j++) {
                    int key = tid * operations + j;
                    concMap.put(key, key); // [What] 线程安全的 put（CAS或synchronized桶头）
                }
                safeLatch.countDown();
            }).start();
        }
        safeLatch.await(15, TimeUnit.SECONDS);
        logBus.info("[CONCURRENT_CONTAINER] ConcurrentHashMap 期望大小=" + expectedSize + "，实际大小=" + concMap.size() +
                "，正确=" + (concMap.size() == expectedSize));
        logs.add("ConcurrentHashMap演示完成");

        return TestResult.builder()
                .testName("ConcurrentHashMap vs HashMap")
                .success(concMap.size() == expectedSize)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of(
                        "expected", expectedSize,
                        "hashMapSize", hashMap.size(),
                        "concMapSize", concMap.size(),
                        "hashMapLost", expectedSize - hashMap.size()))
                .logs(logs)
                .principle("ConcurrentHashMap JDK8 实现：\n" +
                        "桶为空：CAS 插入（无锁）\n" +
                        "桶非空：synchronized 锁桶头节点（细粒度锁）\n" +
                        "读操作：volatile 读，无锁\n" +
                        "扩容：多线程协助迁移数据")
                .conclusion("⚠️ ConcurrentHashMap 的 size() 不精确（并发修改时），用 mappingCount()\n" +
                        "⚠️ putIfAbsent/compute 等复合操作是原子的，但多次 get+put 不是原子的\n" +
                        "⚠️ 不允许 key 或 value 为 null（与 HashMap 不同）\n" +
                        "✅ 替代 Hashtable 和 Collections.synchronizedMap，性能高出数倍")
                .build();
    }

    // ==================== 2. CopyOnWriteArrayList ====================

    /**
     * 【演示】CopyOnWriteArrayList：读多写少的线程安全 List
     *
     * 原理：写时复制（Copy-On-Write）
     *   - 写操作（add/set/remove）：复制整个数组，在副本上修改，再替换引用
     *   - 读操作（get/iterator）：直接读当前数组，不加锁，可与写并发
     *
     * ⚠️ 适用场景：读多写极少（如黑白名单、配置列表）
     *   不适合：写频繁（每次写都复制整个数组，内存和GC开销大）
     */
    public TestResult demonstrateCowList(int readers, int writers) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[CONCURRENT_CONTAINER] ========== CopyOnWriteArrayList 演示，读=" + readers + "，写=" + writers + " ==========");

        // --- 反例：ArrayList 并发访问 ---
        logBus.error("[CONCURRENT_CONTAINER] ❌ 反例：ArrayList 并发读写");
        List<Integer> arrayList = new ArrayList<>();
        for (int i = 0; i < 100; i++) arrayList.add(i); // 预填充数据
        AtomicInteger arrayListExceptions = new AtomicInteger(0);
        CountDownLatch unsafeLatch = new CountDownLatch(readers + writers);

        for (int i = 0; i < readers; i++) {
            new Thread(() -> {
                try {
                    Iterator<Integer> it = arrayList.iterator();
                    while (it.hasNext()) {
                        it.next(); // ⚠️ 写线程同时修改时抛 ConcurrentModificationException
                    }
                } catch (ConcurrentModificationException e) {
                    arrayListExceptions.incrementAndGet();
                    logBus.error("[CONCURRENT_CONTAINER] ArrayList 读时发生 ConcurrentModificationException！");
                } finally {
                    unsafeLatch.countDown();
                }
            }).start();
        }
        for (int i = 0; i < writers; i++) {
            final int wid = i;
            new Thread(() -> {
                try { arrayList.add(wid * 1000); } catch (Exception ignored) {}
                finally { unsafeLatch.countDown(); }
            }).start();
        }
        unsafeLatch.await(10, TimeUnit.SECONDS);
        logBus.error("[CONCURRENT_CONTAINER] ArrayList 发生 ConcurrentModificationException 次数=" + arrayListExceptions.get());

        // --- 正例：CopyOnWriteArrayList ---
        logBus.info("[CONCURRENT_CONTAINER] ✅ 正例：CopyOnWriteArrayList 并发读写");
        CopyOnWriteArrayList<Integer> cowList = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 100; i++) cowList.add(i);
        AtomicInteger cowExceptions = new AtomicInteger(0);
        CountDownLatch safeLatch = new CountDownLatch(readers + writers);

        for (int i = 0; i < readers; i++) {
            final int rid = i;
            new Thread(() -> {
                try {
                    // [What] COW 的迭代器是快照（snapshot），在创建时复制当前数组
                    // [Why] 迭代期间写操作不影响快照，不会 ConcurrentModificationException
                    long count = cowList.stream().count();
                    logBus.info("[CONCURRENT_CONTAINER] 读线程-" + rid + " 读到 " + count + " 个元素（快照）");
                } catch (Exception e) {
                    cowExceptions.incrementAndGet();
                } finally {
                    safeLatch.countDown();
                }
            }).start();
        }
        for (int i = 0; i < writers; i++) {
            final int wid = i;
            new Thread(() -> {
                // [What] 写时复制：lock → 复制数组 → 修改副本 → 替换引用 → unlock
                cowList.add(wid * 1000);
                logBus.warn("[CONCURRENT_CONTAINER] 写线程-" + wid + " 写入完成（触发了数组复制）");
                safeLatch.countDown();
            }).start();
        }
        safeLatch.await(10, TimeUnit.SECONDS);
        logBus.info("[CONCURRENT_CONTAINER] CopyOnWriteArrayList 异常次数=" + cowExceptions.get() + "（应为0）");
        logBus.principle("[CONCURRENT_CONTAINER][原理] COW写时复制：\n" +
                "  写操作：加锁 → Arrays.copyOf复制 → 修改副本 → volatile引用指向新数组 → 解锁\n" +
                "  读操作：直接读volatile引用，无锁，读到的是写前的快照");
        logs.add("CopyOnWriteArrayList演示完成");

        return TestResult.builder()
                .testName("CopyOnWriteArrayList vs ArrayList")
                .success(cowExceptions.get() == 0)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(readers + writers)
                .metrics(Map.of(
                        "arrayListExceptions", arrayListExceptions.get(),
                        "cowExceptions", cowExceptions.get()))
                .logs(logs)
                .principle("CopyOnWriteArrayList 写时复制原理：\n写=加锁+复制整数组+修改+替换引用\n读=无锁直接读（快照）\n迭代：快照不会CME")
                .conclusion("⚠️ 每次写都复制整个数组，写频繁时内存开销极大（GC压力）\n" +
                        "⚠️ 读到的是快照，不是实时数据（最终一致性）\n" +
                        "✅ 适合：读多写极少，如配置列表、黑白名单（一天改几次，一秒读几万次）")
                .build();
    }

    // ==================== 3. 阻塞队列 ====================

    /**
     * 【演示】五种阻塞队列
     *
     * 阻塞队列是线程池的核心组件，也是生产者-消费者模式的最佳实践
     *
     * 阻塞语义：
     *   - 队列满时：put() 阻塞，offer(timeout) 超时，add() 抛异常
     *   - 队列空时：take() 阻塞，poll(timeout) 超时，remove() 抛异常
     *
     * @param type 队列类型：array/linked/priority/delay/sync
     */
    public TestResult demonstrateBlockingQueue(String type) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();

        logBus.info("[CONCURRENT_CONTAINER] ========== 阻塞队列演示：" + type + " ==========");

        return switch (type.toLowerCase()) {
            case "array" -> demonstrateArrayBlockingQueue(startTime, logs);
            case "linked" -> demonstrateLinkedBlockingQueue(startTime, logs);
            case "priority" -> demonstratePriorityBlockingQueue(startTime, logs);
            case "delay" -> demonstrateDelayQueue(startTime, logs);
            case "sync" -> demonstrateSynchronousQueue(startTime, logs);
            default -> throw new IllegalArgumentException("未知队列类型: " + type);
        };
    }

    /** ArrayBlockingQueue：有界，数组实现，一把锁 */
    private TestResult demonstrateArrayBlockingQueue(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[CONCURRENT_CONTAINER] ArrayBlockingQueue：有界阻塞队列，容量=5");
        // [What] 有界队列，put满时阻塞，适合控制生产速度（背压）
        ArrayBlockingQueue<Integer> queue = new ArrayBlockingQueue<>(5);

        CountDownLatch latch = new CountDownLatch(2);
        // 生产者
        new Thread(() -> {
            for (int i = 1; i <= 10; i++) {
                try {
                    logBus.info("[CONCURRENT_CONTAINER] 生产 item=" + i + "，当前队列大小=" + queue.size());
                    queue.put(i); // [What] 队列满时阻塞，直到消费者取走元素
                    logBus.info("[CONCURRENT_CONTAINER] 入队成功 item=" + i);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            latch.countDown();
        }).start();
        // 消费者
        new Thread(() -> {
            for (int i = 0; i < 10; i++) {
                try {
                    Thread.sleep(100); // [What] 慢消费，触发生产者阻塞
                    Integer item = queue.take(); // [What] 队列空时阻塞
                    logBus.info("[CONCURRENT_CONTAINER] 消费 item=" + item);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            latch.countDown();
        }).start();

        latch.await(15, TimeUnit.SECONDS);
        logBus.principle("[CONCURRENT_CONTAINER][原理] ArrayBlockingQueue 使用一把 ReentrantLock + 2个 Condition（notEmpty/notFull）实现阻塞");
        logs.add("ArrayBlockingQueue演示完成");
        return TestResult.builder().testName("ArrayBlockingQueue").success(true)
                .durationMs(System.currentTimeMillis() - startTime).threadCount(2).logs(logs)
                .principle("ArrayBlockingQueue：有界，FIFO，1把锁\nput满阻塞，take空阻塞\n背压控制，防止生产过快")
                .conclusion("⚠️ 有界队列：推荐用于线程池（防止任务堆积OOM）\n✅ 生产比消费快时，队列满自然限速（背压）").build();
    }

    /** LinkedBlockingQueue：默认无界，链表实现，双锁（读写分离） */
    private TestResult demonstrateLinkedBlockingQueue(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[CONCURRENT_CONTAINER] LinkedBlockingQueue：链表实现，读写分离两把锁，吞吐更高");
        // [What] 两把锁（putLock/takeLock），读写不互斥，并发度高于 ArrayBlockingQueue
        LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(100);

        for (int i = 0; i < 5; i++) {
            final int id = i + 1;
            queue.put("任务-" + id);
            logBus.info("[CONCURRENT_CONTAINER] 入队 任务-" + id + "，队列大小=" + queue.size());
        }

        while (!queue.isEmpty()) {
            String item = queue.poll(100, TimeUnit.MILLISECONDS);
            logBus.info("[CONCURRENT_CONTAINER] 出队：" + item);
        }

        logBus.principle("[CONCURRENT_CONTAINER][原理] LinkedBlockingQueue 双锁：\n" +
                "  putLock：控制生产端\n  takeLock：控制消费端\n  读写互不阻塞，吞吐优于 ArrayBlockingQueue");
        logs.add("LinkedBlockingQueue演示完成");
        return TestResult.builder().testName("LinkedBlockingQueue").success(true)
                .durationMs(System.currentTimeMillis() - startTime).threadCount(1).logs(logs)
                .principle("LinkedBlockingQueue：链表，默认无界（Integer.MAX_VALUE），双锁\n生产端putLock，消费端takeLock，并发度更高")
                .conclusion("⚠️ 默认无界，线程池中用它可能导致任务无限堆积OOM\n✅ 使用时最好指定容量：new LinkedBlockingQueue<>(1000)").build();
    }

    /** PriorityBlockingQueue：无界优先级队列 */
    private TestResult demonstratePriorityBlockingQueue(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[CONCURRENT_CONTAINER] PriorityBlockingQueue：按优先级出队");
        // [What] 优先级由 Comparable 或 Comparator 决定，数字小的先出队
        PriorityBlockingQueue<Integer> queue = new PriorityBlockingQueue<>();
        int[] items = {5, 1, 3, 2, 4};
        for (int item : items) {
            queue.put(item);
            logBus.info("[CONCURRENT_CONTAINER] 入队：" + item);
        }
        logBus.info("[CONCURRENT_CONTAINER] 入队顺序：5,1,3,2,4  → 出队顺序（最小堆）：");
        while (!queue.isEmpty()) {
            logBus.info("[CONCURRENT_CONTAINER] 出队：" + queue.take() + "（优先级：数字小优先）");
        }
        logs.add("PriorityBlockingQueue演示完成");
        return TestResult.builder().testName("PriorityBlockingQueue").success(true)
                .durationMs(System.currentTimeMillis() - startTime).threadCount(1).logs(logs)
                .principle("PriorityBlockingQueue：无界，最小堆实现\n按 Comparable/Comparator 排序，take() 取优先级最高（最小）的")
                .conclusion("⚠️ 无界，生产速度远大于消费时会OOM\n⚠️ 相同优先级的元素顺序不确定（不稳定排序）\n✅ 适合：任务调度（高优先级任务先执行）").build();
    }

    /** DelayQueue：延迟执行的队列 */
    private TestResult demonstrateDelayQueue(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[CONCURRENT_CONTAINER] DelayQueue：延迟队列，到期才能取出");

        // [What] DelayQueue 中的元素必须实现 Delayed 接口
        record DelayedTask(String name, long executeTime) implements Delayed {
            @Override
            public long getDelay(TimeUnit unit) {
                // [What] 返回剩余延迟时间，<=0 表示可以取出
                return unit.convert(executeTime - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            }
            @Override
            public int compareTo(Delayed o) {
                // [What] 按到期时间排序，先到期的先出队
                return Long.compare(this.getDelay(TimeUnit.MILLISECONDS), o.getDelay(TimeUnit.MILLISECONDS));
            }
        }

        DelayQueue<DelayedTask> queue = new DelayQueue<>();
        long now = System.currentTimeMillis();

        // [What] 添加不同延迟的任务
        queue.put(new DelayedTask("任务C（300ms后执行）", now + 300));
        queue.put(new DelayedTask("任务A（100ms后执行）", now + 100));
        queue.put(new DelayedTask("任务B（200ms后执行）", now + 200));
        logBus.info("[CONCURRENT_CONTAINER] 已提交3个延迟任务，按到期时间自动排序");

        // [What] take() 会阻塞到最近的任务到期才返回
        for (int i = 0; i < 3; i++) {
            DelayedTask task = queue.take(); // [What] 阻塞等待直到有到期任务
            logBus.info("[CONCURRENT_CONTAINER] " + task.name() + " 到期执行！");
        }
        logs.add("DelayQueue演示完成");
        return TestResult.builder().testName("DelayQueue").success(true)
                .durationMs(System.currentTimeMillis() - startTime).threadCount(1).logs(logs)
                .principle("DelayQueue：基于PriorityQueue，元素实现Delayed接口\ntake()阻塞直到最近的元素到期\n无界队列")
                .conclusion("✅ 适合：订单超时取消、缓存过期、任务调度\n⚠️ 无界，使用时注意内存").build();
    }

    /** SynchronousQueue：同步移交，不存储元素 */
    private TestResult demonstrateSynchronousQueue(long startTime, List<String> logs) throws InterruptedException {
        logBus.info("[CONCURRENT_CONTAINER] SynchronousQueue：容量为0，put必须等take，直接移交");
        // [What] SynchronousQueue 没有容量！put 会阻塞直到有线程 take，反之亦然
        // [Why] CachedThreadPool 就用它实现任务直接移交给空闲线程
        SynchronousQueue<String> queue = new SynchronousQueue<>();
        CountDownLatch latch = new CountDownLatch(2);

        new Thread(() -> {
            try {
                logBus.info("[CONCURRENT_CONTAINER] 生产者准备 put，等待消费者...");
                queue.put("直接移交的数据"); // [What] 阻塞，直到消费者 take
                logBus.info("[CONCURRENT_CONTAINER] 生产者 put 成功，数据已被移交");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { latch.countDown(); }
        }).start();

        Thread.sleep(200); // [What] 让生产者先等

        new Thread(() -> {
            try {
                String data = queue.take(); // [What] 与生产者配对，立即获取数据
                logBus.info("[CONCURRENT_CONTAINER] 消费者 take 成功，data=" + data + "（无缓冲，直接从生产者手里拿）");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { latch.countDown(); }
        }).start();

        latch.await(5, TimeUnit.SECONDS);
        logBus.principle("[CONCURRENT_CONTAINER][原理] SynchronousQueue 无存储：\n" +
                "  put 和 take 必须配对，先到的一方阻塞等待另一方，实现'直接移交'");
        logs.add("SynchronousQueue演示完成");
        return TestResult.builder().testName("SynchronousQueue").success(true)
                .durationMs(System.currentTimeMillis() - startTime).threadCount(2).logs(logs)
                .principle("SynchronousQueue：容量=0，不存储任何元素\nput必须等take配对，直接移交\nCachedThreadPool的任务队列就是它")
                .conclusion("⚠️ 没有缓冲，生产比消费快时生产者阻塞\n✅ 适合：需要直接交接、不需要缓冲的场景\n✅ CachedThreadPool用它实现任务直接分配给空闲线程").build();
    }

    // ==================== 4. 并发安全集合对比 ====================

    /**
     * 【演示】线程安全集合综合对比测试
     *
     * @param threads    并发线程数
     * @param operations 每个线程操作次数
     */
    public TestResult demonstrateSafetyTest(int threads, int operations) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        List<String> logs = new ArrayList<>();
        int expected = threads * operations;

        logBus.info("[CONCURRENT_CONTAINER] ========== 线程安全集合对比测试，线程=" + threads + "，操作=" + operations + " ==========");

        // --- 1. HashMap（不安全）---
        Map<Integer, Integer> hashMap = new HashMap<>();
        AtomicInteger hmOps = new AtomicInteger(0);
        runConcurrent(threads, operations, i -> { hashMap.put(i, i); hmOps.incrementAndGet(); });
        logBus.error("[CONCURRENT_CONTAINER] HashMap：期望=" + expected + "，实际=" + hashMap.size() + "（丢失=" + (expected - hashMap.size()) + "）");

        // --- 2. Collections.synchronizedMap（安全但慢）---
        Map<Integer, Integer> syncMap = Collections.synchronizedMap(new HashMap<>());
        runConcurrent(threads, operations, i -> syncMap.put(i, i));
        logBus.info("[CONCURRENT_CONTAINER] synchronizedMap：实际=" + syncMap.size() + "（期望=" + expected + "，正确=" + (syncMap.size() == expected) + "）");

        // --- 3. ConcurrentHashMap（安全且快）---
        ConcurrentHashMap<Integer, Integer> chm = new ConcurrentHashMap<>();
        runConcurrent(threads, operations, i -> chm.put(i, i));
        logBus.info("[CONCURRENT_CONTAINER] ConcurrentHashMap：实际=" + chm.size() + "（期望=" + expected + "，正确=" + (chm.size() == expected) + "）");

        logBus.principle("[CONCURRENT_CONTAINER][原理] 三种方案对比：\n" +
                "  HashMap：完全不加锁，unsafe\n" +
                "  synchronizedMap：粗粒度锁（整个Map），safe但并发度低\n" +
                "  ConcurrentHashMap：细粒度锁（桶级别），safe且高并发");
        logs.add("安全集合对比测试完成");

        return TestResult.builder()
                .testName("线程安全集合对比测试")
                .success(chm.size() == expected && syncMap.size() == expected)
                .durationMs(System.currentTimeMillis() - startTime)
                .threadCount(threads)
                .metrics(Map.of(
                        "expected", expected,
                        "hashMapSize", hashMap.size(),
                        "syncMapSize", syncMap.size(),
                        "concHashMapSize", chm.size()))
                .logs(logs)
                .principle("三种Map线程安全方案：\nHashMap：不安全，多线程丢数据\nCollections.synchronizedMap：安全，全锁，并发度低\nConcurrentHashMap：安全，分段锁，高并发推荐")
                .conclusion("⚠️ Collections.synchronizedMap 是全锁，所有操作排队，并发性能差\n" +
                        "⚠️ ConcurrentHashMap 复合操作（先get再put）不是原子的，用 computeIfAbsent\n" +
                        "✅ 替换 Hashtable：直接用 ConcurrentHashMap，性能提升明显")
                .build();
    }

    /** 辅助：并发执行操作 */
    private void runConcurrent(int threads, int operations, java.util.function.Consumer<Integer> action) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(threads);
        AtomicInteger counter = new AtomicInteger(0);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < operations; j++) action.accept(counter.getAndIncrement());
                latch.countDown();
            }).start();
        }
        latch.await(15, TimeUnit.SECONDS);
    }
}
