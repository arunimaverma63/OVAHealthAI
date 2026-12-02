package com.example.OVAHealthAI;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class OvaHealthAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OvaHealthAiApplication.class, args);
    }
}