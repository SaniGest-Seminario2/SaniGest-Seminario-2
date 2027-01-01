package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.formatMoney;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toProto;

import com.sanigest.contract.purchasing.v1.Excluded606;
import com.sanigest.contract.purchasing.v1.Excluded606Reason;
import com.sanigest.contract.purchasing.v1.ItbisSplit;
import com.sanigest.contract.purchasing.v1.Problem606;
import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.contract.purchasing.v1.Row606;
import com.sanigest.contract.purchasing.v1.Row606Kind;
import com.sanigest.contract.purchasing.v1.WithheldIt1;
import com.sanigest.contract.purchasing.v1.WithheldTotal;
import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.report.PurchasesIt1;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.utils.export.Report606File;

import java.time.YearMonth;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates the 606 and the IT-1's purchases between the gRPC contract and the domain. A missing value is an empty string. */
@Component
public class TaxReportGrpcMapper {

    static final String INVALID_MONTH = "month: invalidMonth";
    private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

    public long companyId(Purchases606Request request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return request.getCompanyId();
    }

    public YearMonth parseMonth(Purchases606Request request) {
        if (!MONTH.matcher(request.getMonth()).matches()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_MONTH);
        }
        return YearMonth.parse(request.getMonth());
    }

    public Purchases606Response toResponse(Report606 report) {
        var totals = report.totals();
        var response = Purchases606Response.newBuilder()
            .setMonth(report.month().toString()).setTaxId(nullToEmpty(report.taxId()))
            .setInvoiced(formatMoney(totals.invoiced())).setItbis(formatMoney(totals.itbis()))
            .setItbisWithheld(formatMoney(totals.itbisWithheld())).setIsrWithheld(formatMoney(totals.isrWithheld()))
            .setTaxes(PurchaseGrpcMapper.toProto(totals.taxes())).setDrafts(report.drafts());
        report.rows().forEach(row -> response.addRows(toRow(row)));
        report.excluded().forEach(excluded -> response.addExcluded(Excluded606.newBuilder()
            .setPurchaseId(excluded.purchaseId().toString()).setNumber(excluded.number())
            .setSupplierName(excluded.supplierName())
            .setDocumentDate(excluded.documentDate().toString()).setTotal(formatMoney(excluded.total()))
            .setReason(toProto(Excluded606Reason.class, "EXCLUDED_606_REASON_", excluded.reason()))));
        report.withheld().forEach(withheld -> response.addWithheld(WithheldTotal.newBuilder()
            .setConcept(toProto(WithholdingConcept.class, PurchaseGrpcMapper.CONCEPT, withheld.concept()))
            .setRate(formatMoney(withheld.rate())).setBase(formatMoney(withheld.base()))
            .setAmount(formatMoney(withheld.amount()))));
        return response.build();
    }

    public Purchases606FileResponse toFile(Report606 report) {
        return Purchases606FileResponse.newBuilder().setFileName(Report606File.fileName(report))
            .setContent(Report606File.toContent(report)).setRecords(report.valid().size()).build();
    }

    public PurchasesIt1Response toResponse(PurchasesIt1 purchasesIt) {
        var withheld = purchasesIt.withheld();
        return PurchasesIt1Response.newBuilder().setMonth(purchasesIt.month().toString())
            .setToCost(split(purchasesIt.toCost()))
            .setDeductible(split(purchasesIt.deductible())).setProportional(split(purchasesIt.proportional()))
            .setLeftOut(formatMoney(purchasesIt.leftOut()))
            .setDrafts(purchasesIt.drafts())
            .setWithheld(WithheldIt1.newBuilder().setIndividuals(formatMoney(withheld.individuals()))
                .setCompaniesFull(formatMoney(withheld.companiesFull()))
                .setCompaniesPartial(formatMoney(withheld.companiesPartial()))
                .setSimplified18(formatMoney(withheld.simplified18()))
                .setSimplified16(formatMoney(withheld.simplified16()))
                .setInformal18(formatMoney(withheld.informal18())).setInformal16(formatMoney(withheld.informal16())))
            .build();
    }

    private static ItbisSplit split(PurchasesIt1.Split split) {
        return ItbisSplit.newBuilder().setGoods(formatMoney(split.goods())).setServices(formatMoney(split.services()))
            .build();
    }

    private static Row606 toRow(Report606.Row reportRow) {
        var row = Row606.newBuilder()
            .setKind(toProto(Row606Kind.class, "ROW_606_KIND_", reportRow.kind()))
            .setPurchaseId(reportRow.purchaseId().toString())
            .setNumber(reportRow.number()).setSupplierId(reportRow.supplierId().toString())
            .setSupplierName(reportRow.supplierName())
            .setTaxId(nullToEmpty(reportRow.taxId())).setCostType(reportRow.costType()).setNcf(reportRow.ncf())
            .setModifiedNcf(nullToEmpty(reportRow.modifiedNcf()))
            .setDocumentDate(reportRow.documentDate().toString())
            .setPaidOn(reportRow.paidOn() == null ? "" : reportRow.paidOn().toString())
            .setServices(formatMoney(reportRow.services())).setGoods(formatMoney(reportRow.goods()))
            .setItbis(formatMoney(reportRow.itbis()))
            .setItbisWithheld(formatMoney(reportRow.itbisWithheld())).setIsrType(nullToEmpty(reportRow.isrType()))
            .setIsrWithheld(formatMoney(reportRow.isrWithheld())).setPaymentForm(reportRow.paymentForm())
            .setTaxes(PurchaseGrpcMapper.toProto(reportRow.taxes()));
        reportRow.problems().forEach(problem -> row.addProblems(toProto(Problem606.class, "PROBLEM_606_", problem)));
        return row.build();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
