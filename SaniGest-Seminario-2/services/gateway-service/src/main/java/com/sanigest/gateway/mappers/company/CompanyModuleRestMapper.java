package com.sanigest.gateway.mappers.company;

import com.sanigest.contract.company.v1.CompanyModulesResponse;
import com.sanigest.gateway.dtos.company.CompanyModuleBody;

import java.util.List;

public final class CompanyModuleRestMapper {

    private CompanyModuleRestMapper() {}

    public static List<CompanyModuleBody> toModules(CompanyModulesResponse response) {
        return response.getModulesList().stream().map(state -> new CompanyModuleBody(state.getModule(), state.getEnabled(),
            state.getLocked(), state.getPlan(), List.copyOf(state.getRequirementsList()))).toList();
    }
}
