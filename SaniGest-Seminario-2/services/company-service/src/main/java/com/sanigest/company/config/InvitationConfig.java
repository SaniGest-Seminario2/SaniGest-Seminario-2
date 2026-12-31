package com.sanigest.company.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({InvitationProperties.class, InvitationEncryptionProperties.class, CompanyEventProperties.class})
public class InvitationConfig {}
