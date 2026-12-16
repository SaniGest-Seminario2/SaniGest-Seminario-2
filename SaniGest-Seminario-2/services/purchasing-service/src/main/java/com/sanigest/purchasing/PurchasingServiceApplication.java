package com.sanigest.purchasing;

import com.sanigest.security.SecurityConfig;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import(SecurityConfig.class)
public class PurchasingServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(PurchasingServiceApplication.class, args);
    }
}
