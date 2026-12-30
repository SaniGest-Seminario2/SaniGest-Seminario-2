package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.money;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.proto;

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
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.PurchasesIt1;
import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.policy.Report606File;

import java.time.YearMonth;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates the 606 and the IT-1's purchases between the gRPC contract and the domain. A missing value is an empty string. */
@Component
public class TaxReportGrpcMapper {

    static final String INVALID_MONTH = "month: Debe ser un mes AAAA-MM";
    private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

    public long companyId(Purchases606Request request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return request.getCompanyId();
    }

    public YearMonth month(Purchases606Request request) {
        if (!MONTH.matcher(request.getMonth()).matches()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_MONTH);
        }
        return YearMonth.parse(request.getMonth());
    }

    public Purchases606Response toResponse(Report606 report) {
        var totals = report.totals();
        var response = Purchases606Response.newBuilder()
            .setMonth(report.month().toString()).setTaxId(text(report.taxId()))
            .setInvoiced(money(totals.invoiced())).setItbis(money(totals.itbis()))
            .setItbisWithheld(money(totals.itbisWithheld())).setIsrWithheld(money(totals.isrWithheld()))
            .setTaxes(PurchaseGrpcMapper.toProto(totals.taxes())).setDrafts(report.drafts());
        report.rows().forEach(r -> response.addRows(toRow(r)));
        report.excluded().forEach(e -> response.addExcluded(Excluded606.newBuilder()
            .setPurchaseId(e.purchaseId().toString()).setNumber(e.number()).setSupplierName(e.supplierName())
            .setDocumentDate(e.documentDate().toString()).setTotal(money(e.total()))
            .setReason(proto(Excluded606Reason.class, "EXCLUDED_606_REASON_", e.reason()))));
        report.withheld().forEach(w -> response.addWithheld(WithheldTotal.newBuilder()
            .setConcept(proto(WithholdingConcept.class, PurchaseGrpcMapper.CONCEPT, w.concept()))
            .setRate(money(w.rate())).setBase(money(w.base())).setAmount(money(w.amount()))));
        return response.build();
    }

    public Purchases606FileResponse toFile(Report606 report) {
        return Purchases606FileResponse.newBuilder().setFileName(Report606File.name(report))
            .setContent(Report606File.content(report)).setRecords(report.valid().size()).build();
    }

    public PurchasesIt1Response toResponse(PurchasesIt1 p) {
        var w = p.withheld();
        return PurchasesIt1Response.newBuilder().setMonth(p.month().toString()).setToCost(split(p.toCost()))
            .setDeductible(split(p.deductible())).setProportional(split(p.proportional())).setLeftOut(money(p.leftOut()))
            .setDrafts(p.drafts())
            .setWithheld(WithheldIt1.newBuilder().setIndividuals(money(w.individuals()))
                .setCompaniesFull(money(w.companiesFull())).setCompaniesPartial(money(w.companiesPartial()))
                .setSimplified18(money(w.simplified18())).setSimplified16(money(w.simplified16()))
                .setInformal18(money(w.informal18())).setInformal16(money(w.informal16())))
            .build();
    }

    private static ItbisSplit split(PurchasesIt1.Split s) {
        return ItbisSplit.newBuilder().setGoods(money(s.goods())).setServices(money(s.services())).build();
    }

    private static Row606 toRow(Report606.Row r) {
        var row = Row606.newBuilder()
            .setKind(proto(Row606Kind.class, "ROW_606_KIND_", r.kind())).setPurchaseId(r.purchaseId().toString())
            .setNumber(r.number()).setSupplierId(r.supplierId().toString()).setSupplierName(r.supplierName())
            .setTaxId(text(r.taxId())).setCostType(r.costType()).setNcf(r.ncf()).setModifiedNcf(text(r.modifiedNcf()))
            .setDocumentDate(r.documentDate().toString()).setPaidOn(r.paidOn() == null ? "" : r.paidOn().toString())
            .setServices(money(r.services())).setGoods(money(r.goods())).setItbis(money(r.itbis()))
            .setItbisWithheld(money(r.itbisWithheld())).setIsrType(text(r.isrType()))
            .setIsrWithheld(money(r.isrWithheld())).setPaymentForm(r.paymentForm())
            .setTaxes(PurchaseGrpcMapper.toProto(r.taxes()));
        r.problems().forEach(p -> row.addProblems(proto(Problem606.class, "PROBLEM_606_", p)));
        return row.build();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
