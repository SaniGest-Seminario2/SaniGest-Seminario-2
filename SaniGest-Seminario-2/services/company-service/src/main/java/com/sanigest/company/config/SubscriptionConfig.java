package com.sanigest.company.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SubscriptionProperties.class, CompanyEventProperties.class})
public class SubscriptionConfig {}
