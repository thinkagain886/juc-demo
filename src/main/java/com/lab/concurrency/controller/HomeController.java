package com.lab.concurrency.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 主页控制器
 * 负责渲染 Thymeleaf 主页面 index.html
 */
@Controller  // [Why] 使用 @Controller 而非 @RestController，返回视图名而非 JSON
public class HomeController {

    /**
     * 首页路由
     * 访问 http://localhost:8080/ 时渲染 templates/index.html
     *
     * @return 视图名称（Thymeleaf 会在 classpath:/templates/ 下查找 index.html）
     */
    @GetMapping("/")
    public String index() {
        return "index"; // [What] 返回字符串 "index"，Thymeleaf 解析为 /templates/index.html
    }
}
