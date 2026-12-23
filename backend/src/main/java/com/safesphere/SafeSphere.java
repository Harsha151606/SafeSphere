package com.safesphere;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@io.swagger.v3.oas.annotations.OpenAPIDefinition(info=@io.swagger.v3.oas.annotations.info.Info(
    title="SafeSphere Emergency API",version="1.1",description="Versioned emergency resources and compatible legacy routes. Timestamps are UTC milliseconds."))
@SpringBootApplication
@EnableScheduling
public class SafeSphere {
    public static void main(String[] args) {
        SpringApplication.run(SafeSphere.class, args);
    }
}
