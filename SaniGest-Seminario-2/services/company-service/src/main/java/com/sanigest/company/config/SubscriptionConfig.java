package com.sanigest.company.config;

import com.sanigest.company.config.properties.CompanyEventProperties;
import com.sanigest.company.config.properties.SubscriptionProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SubscriptionProperties.class, CompanyEventProperties.class})
public class SubscriptionConfig {}
