package com.sanigest.customer.support;

import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.CustomerType;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;

/** Valid creation commands for the tests. */
public final class CustomerCommands {

    public static final String CEDULA = "00113918205";
    public static final String RNC = "401007551";

    private CustomerCommands() {}

    public static CreateCustomerCommand command(long companyId, CustomerType type, String taxId,
            FiscalReceiptType receipt) {
        return new CreateCustomerCommand(companyId, type, "Juan Pérez", taxId, "809-555-1234", "juan@example.com",
            null, "Calle 1", "Santo Domingo", "Distrito Nacional", CreateCustomerCommand.DEFAULT_COUNTRY, receipt,
            PaymentTerm.CASH, CustomerCategory.REGULAR, CustomerStatus.ACTIVE, null);
    }

    public static CreateCustomerCommand individual(long companyId, String taxId) {
        return command(companyId, CustomerType.INDIVIDUAL, taxId, FiscalReceiptType.FINAL_CONSUMER);
    }
}
