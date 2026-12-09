package com.interview.prep.config;
import java.nio.file.Path;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.*;
@Configuration
public class WebConfig implements WebMvcConfigurer {
    /** 将本地图片目录映射为浏览器可访问的地址。 */
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/static/images/**").addResourceLocations(Path.of("data/assets/images").toUri().toString()+"/");
    }
    /** 创建单线程导入队列，避免同时解析大文件挤占内存。 */
    @Bean public ThreadPoolTaskExecutor importExecutor() {
        var pool=new ThreadPoolTaskExecutor(); pool.setCorePoolSize(1); pool.setMaxPoolSize(1); pool.setQueueCapacity(10);
        pool.setThreadNamePrefix("资料导入-"); pool.initialize(); return pool;
    }
}
