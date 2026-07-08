package com.lab.concurrency;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Java 高并发学习实践平台 — 主启动类
 *
 * 学习目标：了解 Spring Boot 应用的启动机制
 *
 * @SpringBootApplication 是三个注解的组合：
 *   - @SpringBootConfiguration：标记为 Spring 配置类
 *   - @EnableAutoConfiguration：自动配置（扫描 classpath，自动装配 Bean）
 *   - @ComponentScan：扫描当前包及子包下所有 @Component/@Service/@Controller
 */
@SpringBootApplication
public class ConcurrencyLabApplication {

    /**
     * 应用入口方法
     * SpringApplication.run() 会：
     * 1. 创建 Spring ApplicationContext（IoC 容器）
     * 2. 扫描并注册所有 Bean
     * 3. 启动内嵌 Tomcat，监听 8080 端口
     * 4. 完成自动配置（DataSource/Thymeleaf/MVC 等）
     */
    public static void main(String[] args) {
        // [What] 启动 Spring Boot 应用，args 传入命令行参数（如 --server.port=9090）
        SpringApplication.run(ConcurrencyLabApplication.class, args);
    }
}
