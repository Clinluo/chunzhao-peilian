package com.peilian;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.peilian")
public class PeilianApplication {

    public static void main(String[] args) {
        SpringApplication.run(PeilianApplication.class, args);
    }
}
