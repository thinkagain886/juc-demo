package com.lab.concurrency.model;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 统一测试结果返回体
 *
 * 学习目标：所有 API 返回统一格式，前端可以一致地渲染结果
 *
 * 设计原则：
 *   - principle 字段：对应七段式的②③（大白话定义 + 原理解释）
 *   - logs 字段：对应七段式的⑤（带旁白的学习型日志）
 *   - metrics 字段：对应七段式的④（可量化的实验数据）
 *   - conclusion 字段：对应七段式的⑥（踩坑警告 ⚠️）
 */
@Data           // [What] Lombok 自动生成 getter/setter/toString/equals/hashCode
@Builder        // [What] Lombok 提供建造者模式，链式调用构建对象
public class TestResult {

    /** 测试名称，显示在页面卡片标题，如"volatile 可见性演示" */
    private String testName;

    /** 测试是否成功（反例场景下 success=false，正例下 success=true） */
    private boolean success;

    /** 测试耗时（毫秒），用于性能对比图表 */
    private long durationMs;

    /** 参与测试的线程数量 */
    private int threadCount;

    /**
     * 关键指标 Map，存放可量化的测试数据，例如：
     *   "tps" -> 12500
     *   "p50Ms" -> 3
     *   "p99Ms" -> 18
     *   "lostCount" -> 42（数据丢失次数，反例）
     *   "correctCount" -> 10000（正确写入次数，正例）
     */
    private Map<String, Object> metrics;

    /**
     * 执行过程日志列表（带旁白的学习型日志）
     * 格式：[HH:mm:ss.SSS] [模块][线程名] [类型] 消息内容
     * 类型：INFO / WARN / ERROR / PRINCIPLE
     */
    private List<String> logs;

    /**
     * 大白话原理说明（七段式②③）
     * 例："volatile 让一个线程改了变量，其他线程立刻能看到，不会读到'旧缓存'"
     * 配合 ASCII 原理图一起在前端展示
     */
    private String principle;

    /**
     * 测试结论 + 踩坑警告（七段式⑥）
     * 必须包含 ⚠️ 常见误区
     * 例："⚠️ volatile 不能保证原子性！i++ 加了 volatile 仍然线程不安全"
     */
    private String conclusion;
}
