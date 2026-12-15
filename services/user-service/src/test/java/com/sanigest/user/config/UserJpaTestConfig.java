package com.sanigest.user.config;

import com.sanigest.user.entity.User;
import com.sanigest.user.repository.UserRepository;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration(proxyBeanMethods = false)
@EntityScan(basePackageClasses = User.class)
@EnableJpaRepositories(
    basePackageClasses = UserRepository.class
)
public class UserJpaTestConfig {
}