/**
 * Java 高并发学习平台 - 前端主逻辑
 *
 * 模块职责：
 *   1. SSE 日志连接管理（实时接收后端日志）
 *   2. API 调用封装（fetch + loading状态）
 *   3. TestResult 渲染（指标、图表、日志、结论）
 *   4. 导航路由（左侧导航 → 内容区滚动）
 *   5. Chart.js 图表渲染
 */

'use strict';

// ==================== SSE 日志管理 ====================

/**
 * SSE 日志控制台
 * 连接 /api/logs/stream，接收四种类型日志并实时显示
 */
const LogConsole = (() => {
  let eventSource = null;         // SSE 连接对象
  let activeFilter = 'ALL';       // 当前过滤类型
  const MAX_LINES = 500;          // 最多显示500行，防止DOM过大
  const allLogs = [];             // 全量日志缓存（用于过滤重绘）

  /** 建立 SSE 连接 */
  function connect() {
    if (eventSource) eventSource.close(); // 关闭旧连接
    eventSource = new EventSource('/api/logs/stream');

    // 监听所有类型的事件
    ['INFO', 'WARN', 'ERROR', 'PRINCIPLE'].forEach(type => {
      eventSource.addEventListener(type, (e) => {
        appendLog(type, e.data);
      });
    });

    eventSource.onerror = () => {
      // SSE 连接断开时自动重连（浏览器行为），无需手动处理
    };
  }

  /** 追加一条日志 */
  function appendLog(type, message) {
    allLogs.push({ type, message });
    if (allLogs.length > MAX_LINES * 2) allLogs.splice(0, 100); // 裁剪缓存

    if (activeFilter === 'ALL' || activeFilter === type) {
      renderLine(type, message);
    }
  }

  /** 在当前活跃的日志控制台中渲染一行 */
  function renderLine(type, message) {
    const consoles = document.querySelectorAll('.log-console.active-console');
    consoles.forEach(el => {
      const line = document.createElement('div');
      line.className = `log-line type-${type.toLowerCase()}`;
      const content = document.createElement('span');
      content.className = 'content';
      content.textContent = message;
      line.appendChild(content);
      el.appendChild(line);
      // 自动滚动到底部
      el.scrollTop = el.scrollHeight;
    });
  }

  /** 设置过滤类型 */
  function setFilter(type) {
    activeFilter = type;
    // 重绘当前控制台
    const consoles = document.querySelectorAll('.log-console.active-console');
    consoles.forEach(el => {
      el.innerHTML = '';
      allLogs
        .filter(l => type === 'ALL' || l.type === type)
        .forEach(l => {
          const line = document.createElement('div');
          line.className = `log-line type-${l.type.toLowerCase()}`;
          line.innerHTML = `<span class="content">${escapeHtml(l.message)}</span>`;
          el.appendChild(line);
        });
      el.scrollTop = el.scrollHeight;
    });
  }

  /** 清空日志 */
  function clear() {
    allLogs.length = 0;
    document.querySelectorAll('.log-console').forEach(el => {
      el.innerHTML = '<div class="log-empty">日志已清空，点击按钮开始测试...</div>';
    });
  }

  return { connect, setFilter, clear, appendLog };
})();

// ==================== API 调用封装 ====================

/**
 * 统一 fetch 封装
 * @param {string} url     - 接口地址
 * @param {object} options - fetch 选项（method/body 等）
 * @param {HTMLElement} btn - 触发按钮（用于显示 loading 状态）
 * @returns {Promise<object>} TestResult JSON
 */
async function callApi(url, options = {}, btn = null) {
  // 设置 loading 状态，同时预激活日志控制台（SSE 消息在后端执行期间就会到来，必须先激活）
  let originalText = '';
  if (btn) {
    originalText = btn.innerHTML;
    btn.innerHTML = '<span class="spinner"></span> 执行中...';
    btn.disabled = true;

    // 找到所属卡片，提前激活并清空日志控制台
    // ⚠️ 关键：如果在 API 返回后才激活，后端执行期间发出的 SSE 日志全部丢失
    const card = btn.closest('.demo-card');
    if (card) {
      const logConsole = card.querySelector('.log-console');
      if (logConsole) {
        logConsole.classList.add('active-console');
        logConsole.innerHTML = '<div class="log-empty">⏳ 正在执行，日志实时输出中...</div>';
      }
    }
  }

  const defaultOptions = {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    ...options
  };

  try {
    const resp = await fetch(url, defaultOptions);
    if (!resp.ok) {
      const errText = await resp.text();
      throw new Error(`HTTP ${resp.status}: ${errText}`);
    }
    return await resp.json();
  } catch (e) {
    console.error('API调用失败:', e);
    showToast('请求失败: ' + e.message, 'error');
    return null;
  } finally {
    if (btn) {
      btn.innerHTML = originalText;
      btn.disabled = false;
    }
  }
}

// ==================== 结果渲染 ====================

/**
 * 将 TestResult 渲染到卡片的对应区域
 * @param {string}  cardId - 卡片容器 ID
 * @param {object}  result - TestResult 对象
 * @param {object}  chartConfig - 可选的 Chart.js 配置
 */
function renderResult(cardId, result, chartConfig = null) {
  if (!result) return;
  const card = document.getElementById(cardId);
  if (!card) return;

  // 渲染结果横幅
  const banner = card.querySelector('.result-banner');
  if (banner) {
    banner.textContent = result.success
      ? `✅ 测试通过  |  耗时 ${result.durationMs}ms  |  线程数 ${result.threadCount}`
      : `❌ 测试失败（反例演示）  |  耗时 ${result.durationMs}ms`;
    banner.className = `result-banner show ${result.success ? 'success' : 'fail'}`;
  }

  // 渲染指标
  const metricsEl = card.querySelector('.metrics-grid');
  if (metricsEl && result.metrics) {
    metricsEl.innerHTML = Object.entries(result.metrics)
      .filter(([, v]) => typeof v === 'number' || (typeof v === 'string' && v.match(/^\d/)))
      .map(([k, v]) => `
        <div class="metric-card">
          <div class="metric-value">${v}</div>
          <div class="metric-label">${camelToLabel(k)}</div>
        </div>
      `).join('');
  }

  // 渲染 Chart.js 图表（用 try-catch 包裹：CDN 未加载或数据异常时不阻断后续渲染）
  if (chartConfig && result.metrics) {
    try {
      renderChart(card, result.metrics, chartConfig);
    } catch (e) {
      console.warn('图表渲染失败（Chart.js 可能未加载）:', e.message);
    }
  }

  // 渲染原理说明
  const principleEl = card.querySelector('.section-definition');
  if (principleEl && result.principle) {
    principleEl.textContent = result.principle;
  }

  // 渲染踩坑结论
  const gotchaEl = card.querySelector('.gotcha-content');
  if (gotchaEl && result.conclusion) {
    gotchaEl.textContent = result.conclusion;
  }

  // 确保日志控制台已激活（callApi 中已提前激活并清空，这里仅做保障）
  // ⚠️ 不能再 innerHTML = '' —— 执行期间的 SSE 日志已写入，清空会丢失
  const logEl = card.querySelector('.log-console');
  if (logEl) {
    logEl.classList.add('active-console');
  }
}

/** 渲染 Chart.js 柱状图（Chart 未加载时静默跳过） */
function renderChart(card, metrics, config) {
  if (typeof Chart === 'undefined') {
    console.warn('Chart.js 未加载，跳过图表渲染');
    return;
  }
  const canvas = card.querySelector('.chart-canvas');
  if (!canvas) return;
  const ctx = canvas.getContext('2d');

  // 销毁旧图表
  if (canvas._chart) canvas._chart.destroy();

  canvas._chart = new Chart(ctx, {
    type: config.type || 'bar',
    data: {
      labels: config.labels || Object.keys(metrics).filter(k => k.includes('Ms') || k.includes('ms')),
      datasets: [{
        label: config.datasetLabel || '耗时 (ms)',
        data: config.data || config.labels.map(l => metrics[l] || 0),
        backgroundColor: ['#3b82f6', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6'],
        borderRadius: 4,
      }]
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      plugins: {
        legend: { display: false },
        title: { display: !!config.title, text: config.title, color: '#64748b', font: { size: 12 } }
      },
      scales: {
        y: { beginAtZero: true, grid: { color: '#f1f5f9' }, ticks: { color: '#94a3b8' } },
        x: { grid: { display: false }, ticks: { color: '#64748b' } }
      }
    }
  });
}

// ==================== 导航路由 ====================

function navigateTo(sectionId) {
  // 更新侧边栏激活状态
  document.querySelectorAll('.nav-item').forEach(el => {
    el.classList.toggle('active', el.dataset.target === sectionId);
  });

  // 滚动到对应知识点卡片
  const el = document.getElementById(sectionId);
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });

  // 更新知识地图激活节点
  document.querySelectorAll('.map-node').forEach(n => {
    n.classList.toggle('active', n.dataset.group === sectionId.split('-')[0]);
  });
}

// ==================== 工具函数 ====================

function camelToLabel(str) {
  return str
    .replace(/([A-Z])/g, ' $1')
    .replace(/^./, s => s.toUpperCase())
    .replace(/Ms$/, ' (ms)');
}

function escapeHtml(s) {
  return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
}

function showToast(msg, type = 'info') {
  const toast = document.createElement('div');
  toast.style.cssText = `
    position:fixed;bottom:24px;right:24px;padding:10px 16px;
    border-radius:8px;font-size:13px;font-weight:600;z-index:9999;
    background:${type==='error'?'#ef4444':'#3b82f6'};color:white;
    box-shadow:0 4px 12px rgba(0,0,0,0.15);
  `;
  toast.textContent = msg;
  document.body.appendChild(toast);
  setTimeout(() => toast.remove(), 3000);
}

// ==================== 各模块演示函数 ====================

// ---- Module 1: 线程基础 ----

async function runThreadCreate(btn, type) {
  const result = await callApi(`/api/thread/create?type=${type}`, { method: 'GET' }, btn);
  renderResult('card-thread-create', result);
}

async function runLifecycle(btn) {
  const result = await callApi('/api/thread/lifecycle', { method: 'GET' }, btn);
  renderResult('card-thread-lifecycle', result);
}

async function runInterrupt(btn) {
  const result = await callApi('/api/thread/interrupt', {}, btn);
  renderResult('card-thread-interrupt', result);
}

async function runProducerConsumer(btn) {
  const producers = document.getElementById('pc-producers').value;
  const consumers = document.getElementById('pc-consumers').value;
  const result = await callApi(`/api/thread/producer-consumer?producers=${producers}&consumers=${consumers}`, {}, btn);
  renderResult('card-thread-pc', result);
}

async function runThreadLocal(btn) {
  const result = await callApi('/api/thread/threadlocal', { method: 'GET' }, btn);
  renderResult('card-thread-local', result);
}

// ---- Module 2: 线程池 ----

async function runBuiltinPool(btn, type) {
  const tasks = document.getElementById('pool-tasks').value || 20;
  const delay = document.getElementById('pool-delay').value || 100;
  const result = await callApi(`/api/pool/builtin?type=${type}&tasks=${tasks}&delay=${delay}`, {}, btn);
  renderResult('card-pool-builtin', result, {
    labels: ['任务数', '完成数', '线程数'],
    data: result?.metrics ? [result.metrics.taskCount, result.metrics.completedCount, result.metrics.distinctThreads] : [],
    title: '线程池执行情况'
  });
}

async function runCustomPool(btn) {
  const body = {
    coreSize: +document.getElementById('pool-core').value,
    maxSize: +document.getElementById('pool-max').value,
    queueSize: +document.getElementById('pool-queue').value,
    rejectPolicy: document.getElementById('pool-policy').value,
    taskCount: +document.getElementById('pool-task-count').value
  };
  const result = await callApi('/api/pool/custom', { body: JSON.stringify(body) }, btn);
  renderResult('card-pool-custom', result, {
    labels: ['完成', '被拒绝'],
    data: result?.metrics ? [result.metrics.completedCount, result.metrics.rejectedCount] : [],
    title: '任务完成 vs 被拒绝'
  });
}

async function runSubmitDemo(btn) {
  const result = await callApi('/api/pool/submit', { method: 'POST' }, btn);
  renderResult('card-pool-submit', result);
}

async function runCompletableFuture(btn, scenario) {
  const result = await callApi(`/api/pool/completable-future?scenario=${scenario}`, {}, btn);
  renderResult('card-pool-cf', result);
}

async function runForkJoin(btn) {
  const size = document.getElementById('fj-size').value || 1000000;
  const result = await callApi(`/api/pool/forkjoin?arraySize=${size}`, {}, btn);
  renderResult('card-pool-forkjoin', result, {
    labels: ['顺序(ms)', 'ForkJoin(ms)'],
    data: result?.metrics ? [result.metrics.sequentialMs, result.metrics.forkJoinMs] : [],
    title: '单线程 vs ForkJoin 耗时对比'
  });
}

async function runStressTest(btn) {
  const body = {
    taskCount: +document.getElementById('stress-tasks').value,
    taskDuration: +document.getElementById('stress-duration').value
  };
  const result = await callApi('/api/pool/stress-test', { body: JSON.stringify(body) }, btn);
  renderResult('card-pool-stress', result, {
    labels: ['P50(ms)', 'P95(ms)', 'P99(ms)'],
    data: result?.metrics ? [result.metrics.p50Ms, result.metrics.p95Ms, result.metrics.p99Ms] : [],
    title: '延迟分位数'
  });
}

// ---- Module 3: 锁机制 ----

async function runSynchronized(btn, type) {
  const threads = document.getElementById('sync-threads').value || 10;
  const result = await callApi(`/api/lock/synchronized?type=${type}&threads=${threads}`, {}, btn);
  renderResult('card-lock-sync', result, {
    labels: ['不加锁(实际)', '加锁(实际)', '期望值'],
    data: result?.metrics ? [result.metrics.unsafeResult, result.metrics.safeResult, result.metrics.expected] : [],
    title: '加锁前后结果对比'
  });
}

async function runVolatile(btn, withVolatile) {
  const result = await callApi(`/api/lock/volatile?withVolatile=${withVolatile}`, { method: 'GET' }, btn);
  renderResult('card-lock-volatile', result);
}

async function runCas(btn) {
  const threads = document.getElementById('cas-threads').value || 50;
  const ops = document.getElementById('cas-ops').value || 1000;
  const result = await callApi(`/api/lock/cas?threads=${threads}&operations=${ops}`, {}, btn);
  renderResult('card-lock-cas', result, {
    labels: ['AtomicInteger(ms)', 'synchronized(ms)'],
    data: result?.metrics ? [result.metrics.atomicMs, result.metrics.syncMs] : [],
    title: 'CAS vs synchronized 耗时'
  });
}

async function runAqs(btn, type) {
  const threads = document.getElementById('aqs-threads').value || 5;
  const result = await callApi(`/api/lock/aqs?type=${type}&threads=${threads}`, {}, btn);
  renderResult('card-lock-aqs', result);
}

async function runReentrant(btn, mode) {
  const result = await callApi(`/api/lock/reentrant?mode=${mode}`, {}, btn);
  renderResult('card-lock-reentrant', result);
}

async function runReadWrite(btn) {
  const readers = document.getElementById('rw-readers').value || 8;
  const writers = document.getElementById('rw-writers').value || 2;
  const result = await callApi(`/api/lock/readwrite?readers=${readers}&writers=${writers}`, {}, btn);
  renderResult('card-lock-rw', result);
}

async function runStamped(btn) {
  const readers = document.getElementById('sl-readers').value || 10;
  const writers = document.getElementById('sl-writers').value || 2;
  const result = await callApi(`/api/lock/stamped?readers=${readers}&writers=${writers}`, {}, btn);
  renderResult('card-lock-stamped', result, {
    labels: ['乐观读成功', '升级悲观读'],
    data: result?.metrics ? [result.metrics.optimisticSuccess, result.metrics.optimisticFail] : [],
    title: '乐观读成功 vs 失败升级'
  });
}

async function runDeadlock(btn, detect) {
  const result = await callApi(`/api/lock/deadlock?detect=${detect}`, {}, btn);
  renderResult('card-lock-deadlock', result);
}

async function runBenchmark(btn) {
  const threads = document.getElementById('bench-threads').value || 20;
  const ops = document.getElementById('bench-ops').value || 10000;
  const result = await callApi(`/api/lock/benchmark?threads=${threads}&operations=${ops}`, {}, btn);
  renderResult('card-lock-bench', result, {
    labels: ['synchronized', 'ReentrantLock', 'AtomicLong', 'LongAdder'],
    data: result?.metrics ? [
      result.metrics.synchronizedMs,
      result.metrics.reentrantLockMs,
      result.metrics.atomicLongMs,
      result.metrics.longAdderMs
    ] : [],
    title: '四种锁耗时对比 (ms，越小越好)'
  });
}

// ---- Module 4: 并发容器 ----

async function runConcurrentHashMap(btn) {
  const threads = document.getElementById('chm-threads').value || 20;
  const ops = document.getElementById('chm-ops').value || 500;
  const result = await callApi(`/api/container/concurrent-hashmap?threads=${threads}&operations=${ops}`, {}, btn);
  renderResult('card-container-chm', result, {
    labels: ['HashMap实际大小', 'ConcHashMap大小', '期望大小'],
    data: result?.metrics ? [result.metrics.hashMapSize, result.metrics.concMapSize, result.metrics.expected] : [],
    title: 'HashMap vs ConcurrentHashMap 数据完整性'
  });
}

async function runCowList(btn) {
  const readers = document.getElementById('cow-readers').value || 10;
  const writers = document.getElementById('cow-writers').value || 2;
  const result = await callApi(`/api/container/cow-list?readers=${readers}&writers=${writers}`, {}, btn);
  renderResult('card-container-cow', result, {
    labels: ['ArrayList异常', 'COWList异常'],
    data: result?.metrics ? [result.metrics.arrayListExceptions, result.metrics.cowExceptions] : [],
    title: 'ConcurrentModificationException 次数（越少越好）'
  });
}

async function runBlockingQueue(btn, type) {
  const result = await callApi(`/api/container/blocking-queue?type=${type}`, {}, btn);
  renderResult('card-container-bq', result);
}

async function runSafetyTest(btn) {
  const threads = document.getElementById('safety-threads').value || 20;
  const ops = document.getElementById('safety-ops').value || 500;
  const result = await callApi(`/api/container/safety-test?threads=${threads}&operations=${ops}`, {}, btn);
  renderResult('card-container-safety', result, {
    labels: ['HashMap', 'synchronizedMap', 'ConcurrentHashMap'],
    data: result?.metrics ? [result.metrics.hashMapSize, result.metrics.syncMapSize, result.metrics.concHashMapSize] : [],
    title: '实际存储条数（期望一致）'
  });
}

// ---- Module 5: 工具类 ----

async function runCountdown(btn) {
  const parties = document.getElementById('cdl-parties').value || 5;
  const result = await callApi(`/api/sync/countdown?parties=${parties}`, {}, btn);
  renderResult('card-sync-cdl', result);
}

async function runBarrier(btn) {
  const parties = document.getElementById('cb-parties').value || 5;
  const rounds = document.getElementById('cb-rounds').value || 3;
  const result = await callApi(`/api/sync/barrier?parties=${parties}&rounds=${rounds}`, {}, btn);
  renderResult('card-sync-cb', result);
}

async function runSemaphore(btn) {
  const permits = document.getElementById('sem-permits').value || 3;
  const threads = document.getElementById('sem-threads').value || 10;
  const result = await callApi(`/api/sync/semaphore?permits=${permits}&threads=${threads}`, {}, btn);
  renderResult('card-sync-sem', result, {
    labels: ['许可数(permits)', '总线程数', '最大并发数'],
    data: result?.metrics ? [result.metrics.permits, result.metrics.threads, result.metrics.maxConcurrent] : [],
    title: '限流效果：最大并发不超过permits'
  });
}

async function runExchanger(btn) {
  const result = await callApi('/api/sync/exchanger', {}, btn);
  renderResult('card-sync-exc', result);
}

async function runPhaser(btn) {
  const phases = document.getElementById('ph-phases').value || 3;
  const parties = document.getElementById('ph-parties').value || 4;
  const result = await callApi(`/api/sync/phaser?phases=${phases}&parties=${parties}`, {}, btn);
  renderResult('card-sync-ph', result);
}

// ==================== 初始化 ====================


document.addEventListener('DOMContentLoaded', () => {
  // 建立 SSE 连接
  LogConsole.connect();

  // 绑定导航点击
  document.querySelectorAll('.nav-item').forEach(item => {
    item.addEventListener('click', () => navigateTo(item.dataset.target));
  });

  // 绑定日志过滤按钮
  document.querySelectorAll('.filter-btn').forEach(btn => {
    btn.addEventListener('click', () => {
      const type = btn.dataset.filter;
      document.querySelectorAll('.filter-btn').forEach(b => b.classList.remove('active'));
      btn.classList.add('active');
      LogConsole.setFilter(type);
    });
  });

  // 默认激活第一个导航
  const firstNav = document.querySelector('.nav-item');
  if (firstNav) navigateTo(firstNav.dataset.target);

  console.log('Java 高并发学习平台初始化完成，SSE 日志通道已建立');
});
