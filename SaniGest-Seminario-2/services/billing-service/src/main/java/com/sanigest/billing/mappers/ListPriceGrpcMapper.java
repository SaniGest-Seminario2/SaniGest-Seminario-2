package com.sanigest.billing.mappers;

import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.contract.billing.v1.CustomerListPrice;
import com.sanigest.contract.billing.v1.FindListPricesRequest;
import com.sanigest.contract.billing.v1.FindListPricesResponse;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates the query of a customer's prices between the gRPC contract and the domain. */
@Component
public class ListPriceGrpcMapper {

    /** @param quantities units of each item, adding up its lines */
    public record Query(long companyId, UUID customerId, LocalDate date, Map<UUID, BigDecimal> quantities) {}

    /** @throws ServiceException INVALID_ARGUMENT with {@code field: code; ...} */
    public Query toQuery(FindListPricesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        UUID customerId = InvoiceGrpcMapper.parseUuid(request.getCustomerId(), "customerId", errors);
        if (request.getCustomerId().isBlank()) errors.reject("customerId", "required");
        LocalDate date = InvoiceGrpcMapper.parseDate(request.getDate(), "date", errors);
        if (request.getDate().isBlank()) errors.reject("date", "required");
        if (request.getLinesCount() > InvoicePolicy.MAX_LINES) errors.reject("lines", "maxItems(max=" + InvoicePolicy.MAX_LINES + ")");
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            UUID productId = InvoiceGrpcMapper.parseUuid(line.getProductId(), "lines[" + i + "].productId", errors);
            BigDecimal quantity = InvoiceGrpcMapper.parseDecimal(line.getQuantity(), "lines[" + i + "].quantity", errors);
            if (line.getProductId().isBlank()) errors.reject("lines[" + i + "].productId", "required");
            if (line.getQuantity().isBlank()) errors.reject("lines[" + i + "].quantity", "required");
            if (productId != null && quantity != null) quantities.merge(productId, quantity, BigDecimal::add);
        }
        InvoiceGrpcMapper.throwIfInvalid(errors);
        return new Query(request.getCompanyId(), customerId, date, quantities);
    }

    public FindListPricesResponse toResponse(Map<UUID, SalePrice> prices) {
        var response = FindListPricesResponse.newBuilder();
        prices.forEach((productId, price) -> response.addPrices(CustomerListPrice.newBuilder().setProductId(productId.toString())
            .setUnitPrice(InvoiceGrpcMapper.formatMoney(price.unitPrice())).setPriceListId(price.priceListId().toString())
            .setPriceListName(price.priceListName())));
        return response.build();
    }
}
