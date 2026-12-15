package com.sanigest.company.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({InvitationProperties.class, InvitationEncryptionProperties.class, OutboxProperties.class})
public class InvitationConfig {}
