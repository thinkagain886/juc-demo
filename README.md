# JUC-Demo —— Java 高并发可视化学习平台

> 问题驱动 · 现象可见 · 原理解释 · 代码印证

一个基于 **Spring Boot 3.x + Java 17** 构建的交互式学习平台，通过前端可视化 + 实时日志流，帮助开发者直观理解 Java 并发编程的核心机制。

---

## 技术栈

| 层级 | 技术 |
|---|---|
| 后端框架 | Spring Boot 3.2.5 / Java 17 |
| 实时日志 | Server-Sent Events（SSE） |
| 前端 | Thymeleaf + Vanilla JS + Chart.js |
| 构建工具 | Maven |
| 数据库 | H2（内存，无需安装） |

---

## 五大学习模块

### 🧵 一、线程基础（Thread）
| 实验 | 内容 |
|---|---|
| 创建线程的三种方式 | Thread / Runnable / Callable+FutureTask 对比 |
| 线程生命周期 | NEW → RUNNABLE → BLOCKED → WAITING → TERMINATED 状态机 |
| execute vs submit | 无返回值/有返回值/异常处理全面对比，Future API 详解 |
| 线程中断机制 | `interrupt()` / `isInterrupted()` / sleep 期间中断 |
| 线程通信 | wait/notify、生产者消费者模型 |

### 🏊 二、线程池（ThreadPool）
| 实验 | 内容 |
|---|---|
| execute / submit / Future | Runnable vs Callable，Future.get() 阻塞原理，异常封装 |
| 四种内置线程池 | Fixed / Cached / Single / Scheduled 对比及 OOM 风险 |
| 自定义 ThreadPoolExecutor | 七大参数详解，四种拒绝策略（附参数计算公式） |
| CompletableFuture | chain / combine / allOf / anyOf / exceptionally / thenCompose / 电商下单实战 |
| ForkJoin | 分治并行，工作窃取算法，单线程 vs ForkJoin 耗时对比 |
| 压测 TPS/P99 | 线程池在高负载下的吞吐量与延迟指标可视化 |

### 🔒 三、锁机制（Lock）
| 实验 | 内容 |
|---|---|
| synchronized | 对象锁 / 类锁 / 可重入特性演示 |
| ReentrantLock | 公平锁 vs 非公平锁，tryLock 超时，lockInterruptibly |
| ReadWriteLock | 读写分离，读读并行 vs 读写互斥 |
| 死锁演示 | 死锁复现 + 检测 + 预防策略 |

### 📦 四、并发容器（Container）
| 实验 | 内容 |
|---|---|
| ConcurrentHashMap | 并发安全 vs HashMap，分段锁原理 |
| CopyOnWriteArrayList | 写时复制，读多写少场景 |
| BlockingQueue | ArrayBlockingQueue / LinkedBlockingQueue，生产者消费者 |
| 原子类 | AtomicInteger / AtomicLong / LongAdder 性能对比 |

### 🔄 五、同步工具（Sync）
| 实验 | 内容 |
|---|---|
| CountDownLatch | 多任务等待完成，模拟并发启动 |
| CyclicBarrier | 多线程对齐屏障，可复用 |
| Semaphore | 限流器，控制并发资源访问数 |
| StampedLock | 乐观读锁，读写性能对比 |

---

## 快速启动

**前置条件：** JDK 17+、Maven 3.8+

```bash
git clone git@github.com:thinkagain886/juc-demo.git
cd juc-demo
mvn spring-boot:run
```

浏览器访问：[http://localhost:8080](http://localhost:8080)

---

## 核心特性

**实时日志流（SSE）**  
每次点击实验按钮，后端通过 Server-Sent Events 将日志逐条推送到前端日志控制台，可以看到每个线程的实际执行顺序。

**可视化图表**  
关键实验（线程池压测、ForkJoin 对比）通过 Chart.js 渲染耗时/吞吐量折线图，直观展示性能差异。

**教学注释规范**  
每行代码均有 `[What]` / `[Why]` / `[Principle]` 注释，配合 5 层日志标准（TRACE→DEBUG→INFO→WARN→ERROR），方便逐行理解。

---

## 项目结构

```
src/main/java/com/lab/concurrency/
├── ConcurrencyLabApplication.java     # 启动类
├── controller/                        # REST 接口层
│   ├── ThreadController.java          # /api/thread/**
│   ├── PoolController.java            # /api/pool/**
│   ├── LockController.java            # /api/lock/**
│   ├── ContainerController.java       # /api/container/**
│   ├── SyncController.java            # /api/sync/**
│   └── SseController.java             # /api/logs/stream（SSE）
├── service/                           # 业务实现层
│   ├── thread/ThreadService.java
│   ├── pool/PoolService.java
│   ├── lock/LockService.java
│   ├── container/ContainerService.java
│   └── sync/SyncService.java
├── infrastructure/
│   └── LogEventBus.java               # SSE 推送核心组件
└── model/TestResult.java              # 统一响应模型

src/main/resources/
├── templates/index.html               # Thymeleaf 主页面
├── static/css/style.css               # 样式
├── static/js/app.js                   # 前端逻辑
├── static/js/chart.umd.min.js         # Chart.js 本地资源
└── application.yml                    # 配置
```

---

## 页面截图

> 启动后访问 http://localhost:8080，左侧导航栏选择实验模块，点击按钮即可看到实时日志和图表。

---

## License

MIT
