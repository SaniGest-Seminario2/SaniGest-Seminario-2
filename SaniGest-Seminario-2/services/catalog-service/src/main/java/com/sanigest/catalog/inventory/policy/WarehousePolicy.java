package com.sanigest.catalog.inventory.policy;

import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

/** Rules of editing a warehouse. The company never runs out of a default one, and it is always active. */
public final class WarehousePolicy {

    static final String NAME_REQUIRED = "required";
    static final String DEFAULT_REQUIRED = "warehouseDefaultRequired";
    static final String DEFAULT_INACTIVE = "warehouseDefaultInactive";
    static final String IN_USE = "warehouseInUse";

    private WarehousePolicy() {}

    /**
     * @param inUse it has units or reservations that have not expired
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static void checkChange(Warehouse current, SaveWarehouseCommand values, boolean inUse) {
        var errors = new ValidationErrors();
        // The system name can be kept, but a name of the company's own cannot be deleted.
        if (values.name() == null && current.name() != null) errors.reject("name", NAME_REQUIRED);
        if (current.isDefault() && !values.isDefault()) errors.reject("isDefault", DEFAULT_REQUIRED);
        if (!values.active()) {
            if (values.isDefault()) errors.reject("active", DEFAULT_INACTIVE);
            else if (current.active() && inUse) errors.reject("active", IN_USE);
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
