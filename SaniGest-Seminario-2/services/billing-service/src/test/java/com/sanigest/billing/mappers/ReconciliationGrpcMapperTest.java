package com.sanigest.billing.mappers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.contract.billing.v1.ImportStatementRequest;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReconciliationGrpcMapperTest {

    private final ReconciliationGrpcMapper mapper = new ReconciliationGrpcMapper();

    @Test
    void aWithdrawalIsNegativeAndADepositPositive() {
        assertEquals(List.of(new BigDecimal("-25.00"), new BigDecimal("1000.50")),
            mapper.toRows(request("-25.00", "1000.50")).stream().map(StatementRow::amount).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"--5", "-", "+5", "5-", "- 5x"})
    void rejectsWhatIsNotAnAmount(String amount) {
        assertThrows(ServiceException.class, () -> mapper.toRows(request(amount)));
    }

    private static ImportStatementRequest request(String... amounts) {
        var request = ImportStatementRequest.newBuilder();
        for (String amount : amounts) {
            request.addRows(com.sanigest.contract.billing.v1.StatementRow.newBuilder().setDate("2026-12-01")
                .setDescription("Línea").setAmount(amount));
        }
        return request.build();
    }
}
