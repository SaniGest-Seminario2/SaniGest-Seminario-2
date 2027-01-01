package com.sanigest.company.mappers;

import com.sanigest.company.dtos.view.CompanyModuleView;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.contract.company.v1.CompanyModuleState;
import com.sanigest.contract.company.v1.CompanyModulesResponse;
import com.sanigest.validation.ValidationErrors;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Translation of the modules between Protobuf and the internal model. It only validates their names. */
public final class CompanyModuleGrpcMapper {

    private CompanyModuleGrpcMapper() {}

    /** {@code null}, with its error, if the name is not of a module. */
    public static CompanyModule toModule(String name, ValidationErrors errors) {
        var module = errors.parseEnum(CompanyModule.class, name, "module");
        if (module == null) errors.reject("module", "required");
        return module;
    }

    public static Map<CompanyModule, Boolean> toChoices(Map<String, Boolean> modules, ValidationErrors errors) {
        var choices = new EnumMap<CompanyModule, Boolean>(CompanyModule.class);
        modules.forEach((name, enabled) -> {
            var module = toModule(name, errors);
            if (module != null) choices.put(module, enabled);
        });
        return choices;
    }

    public static CompanyModulesResponse toResponse(Long companyId, List<CompanyModuleView> modules) {
        return CompanyModulesResponse.newBuilder().setCompanyId(companyId)
            .addAllModules(modules.stream().map(CompanyModuleGrpcMapper::toState).toList()).build();
    }

    private static CompanyModuleState toState(CompanyModuleView view) {
        return CompanyModuleState.newBuilder().setModule(view.module().name()).setEnabled(view.enabled())
            .setLocked(view.locked()).setPlan(view.plan().name())
            .addAllRequirements(view.requirements().stream().map(Enum::name).toList()).build();
    }
}
