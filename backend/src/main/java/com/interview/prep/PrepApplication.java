package com.interview.prep;
import java.nio.file.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.mybatis.spring.annotation.MapperScan;
@SpringBootApplication
@MapperScan("com.interview.prep.mapper")
public class PrepApplication {
    /** 创建本地数据目录并启动后端。 */
    public static void main(String[] args) throws Exception {
        Files.createDirectories(Path.of("data"));
        SpringApplication.run(PrepApplication.class,args);
    }
}
