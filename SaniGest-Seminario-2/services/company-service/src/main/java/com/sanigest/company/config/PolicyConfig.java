package com.sanigest.company.config;

import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.policy.MembershipManagementPolicy;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the policies here because the {@code policy} package does not depend on Spring. */
@Configuration(proxyBeanMethods = false)
public class PolicyConfig {

    @Bean
    public CompanyRoleDelegationPolicy companyRoleDelegationPolicy() {
        return new CompanyRoleDelegationPolicy();
    }

    @Bean
    public MembershipManagementPolicy membershipManagementPolicy(CompanyRoleDelegationPolicy delegation) {
        return new MembershipManagementPolicy(delegation);
    }
}
