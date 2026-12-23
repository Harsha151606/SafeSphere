package com.safesphere;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SafeSphere {
    public static void main(String[] args) {
        SpringApplication.run(SafeSphere.class, args);
    }
}
