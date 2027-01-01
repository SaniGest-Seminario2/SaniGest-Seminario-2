package com.sanigest.company.config;

import com.sanigest.company.config.properties.CompanyEventProperties;
import com.sanigest.company.config.properties.InvitationEncryptionProperties;
import com.sanigest.company.config.properties.InvitationProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({InvitationProperties.class, InvitationEncryptionProperties.class, CompanyEventProperties.class})
public class InvitationConfig {}
