package com.sanigest.purchasing.support;

import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;

/** Valid creation commands for the tests. */
public final class SupplierCommands {

    public static final String CEDULA = "00113918205";
    public static final String RNC = "401007551";

    private SupplierCommands() {}

    public static CreateSupplierCommand command(long companyId, String taxId, SupplierPaymentTerm term, Integer days) {
        return new CreateSupplierCommand(companyId, "Distribuidora Sol SRL", taxId, "Luis Gómez", "809-555-1234",
            "compras@sol.do", "Av. 27 de Febrero", SupplyType.BOTH, SupplierCategory.MAINTENANCE, term, days,
            SupplierStatus.ACTIVE, null);
    }

    public static CreateSupplierCommand cash(long companyId, String taxId) {
        return command(companyId, taxId, SupplierPaymentTerm.CASH, null);
    }
}
