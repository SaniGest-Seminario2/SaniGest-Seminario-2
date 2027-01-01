package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.ReceivableGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.CollectionReminderFacade;
import com.sanigest.billing.utils.facade.OpeningReceivableFacade;
import com.sanigest.billing.utils.facade.ReceivableFacade;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableRequest;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.GetReminderScheduleRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsRequest;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.contract.billing.v1.ReminderScheduleResponse;
import com.sanigest.contract.billing.v1.SendCollectionReminderRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderResponse;
import com.sanigest.contract.billing.v1.UpdateReminderScheduleRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of accounts receivable and collections. The interceptors already validated the JWT and the
 * calling service; here that JWT is forwarded to User and Company Service. Amounts, references and notes are never
 * logged: only IDs, codes and duration.
 */
@Component
public class ReceivableGrpcService extends ReceivableServiceGrpc.ReceivableServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ReceivableGrpcService.class);
    private static final String LIST = "ListReceivables";
    private static final String BY_CUSTOMER = "ListReceivablesByCustomer";
    private static final String GET = "GetReceivable";
    private static final String BALANCES = "GetCustomerBalances";
    private static final String CUSTOMER_PAYMENTS = "ListCustomerPayments";
    private static final String REGISTER = "RegisterPayment";
    private static final String IMPORT_OPENING = "ImportOpeningReceivables";
    private static final String DELETE_OPENING = "DeleteOpeningReceivable";

    private static final String REMIND = "SendCollectionReminder";
    private static final String GET_SCHEDULE = "GetReminderSchedule";
    private static final String UPDATE_SCHEDULE = "UpdateReminderSchedule";

    private final ReceivableGrpcMapper mapper;
    private final ReceivableFacade receivables;
    private final OpeningReceivableFacade openings;
    private final CollectionReminderFacade reminders;
    private final BillingOperationMetrics metrics;

    public ReceivableGrpcService(ReceivableGrpcMapper mapper, ReceivableFacade receivables,
            OpeningReceivableFacade openings, CollectionReminderFacade reminders, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.receivables = receivables;
        this.openings = openings;
        this.reminders = reminders;
        this.metrics = metrics;
    }

    /** The search text is not logged. */
    @Override
    public void listReceivables(ListReceivablesRequest request, StreamObserver<ListReceivablesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(receivables.list(query, currentAuthorization(),
                invoice -> mapper.toSummary(invoice, query.today())));
        }, metricsListener(LIST));
    }

    @Override
    public void listReceivablesByCustomer(ListReceivablesByCustomerRequest request,
            StreamObserver<ListReceivablesByCustomerResponse> observer) {
        GrpcUnaryHandler.unary(log, BY_CUSTOMER, observer,
            () -> mapper.toResponse(receivables.byCustomer(mapper.toQuery(request), currentAuthorization())),
            metricsListener(BY_CUSTOMER));
    }

    @Override
    public void getCustomerBalances(GetCustomerBalancesRequest request,
            StreamObserver<CustomerBalancesResponse> observer) {
        GrpcUnaryHandler.unary(log, BALANCES, observer, () -> {
            var ids = mapper.toCustomerIds(request);
            return mapper.toBalancesResponse(receivables.listCustomerBalances(request.getCompanyId(), ids,
                currentAuthorization()));
        }, metricsListener(BALANCES));
    }

    @Override
    public void getReceivable(GetReceivableRequest request, StreamObserver<ReceivableResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var detail = receivables.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()),
                currentAuthorization());
            return mapper.toResponse(detail);
        }, metricsListener(GET));
    }

    @Override
    public void listCustomerPayments(ListCustomerPaymentsRequest request,
            StreamObserver<ListCustomerPaymentsResponse> observer) {
        GrpcUnaryHandler.unary(log, CUSTOMER_PAYMENTS, observer,
            () -> mapper.toResponse(receivables.listCustomerPayments(mapper.toQuery(request), currentAuthorization())),
            metricsListener(CUSTOMER_PAYMENTS));
    }

    /** The response is emitted after the commit (or it is the collection already recorded with the same key). */
    @Override
    public void registerPayment(RegisterPaymentRequest request, StreamObserver<RegisterPaymentResponse> observer) {
        GrpcUnaryHandler.unary(log, REGISTER, observer, () -> {
            var command = mapper.toCommand(request);
            var result = receivables.register(command, currentAuthorization());
            log.info("{}: companyId={}, invoiceId={}, paymentId={}", REGISTER, command.companyId(),
                command.invoiceId(), result.payment().getId());
            return mapper.toResponse(result);
        }, metricsListener(REGISTER));
    }

    /** The response is emitted after the commit. */
    @Override
    public void importOpeningReceivables(ImportOpeningReceivablesRequest request,
            StreamObserver<ImportOpeningReceivablesResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT_OPENING, observer, () -> {
            var result = openings.importAll(request.getCompanyId(), mapper.toOpeningReceivables(request),
                request.getValidateOnly(), currentAuthorization());
            if (!request.getValidateOnly()) {
                log.info("{}: companyId={}, new={}, existing={}", IMPORT_OPENING, request.getCompanyId(), result.newCount(),
                    result.existing().size());
            }
            return mapper.toResponse(result);
        }, metricsListener(IMPORT_OPENING));
    }

    @Override
    public void deleteOpeningReceivable(DeleteOpeningReceivableRequest request,
            StreamObserver<DeleteOpeningReceivableResponse> observer) {
        GrpcUnaryHandler.unary(log, DELETE_OPENING, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            var invoiceId = mapper.toInvoiceId(request.getInvoiceId());
            openings.delete(request.getCompanyId(), invoiceId, currentAuthorization());
            log.info("{}: companyId={}, invoiceId={}", DELETE_OPENING, request.getCompanyId(), invoiceId);
            return DeleteOpeningReceivableResponse.getDefaultInstance();
        }, metricsListener(DELETE_OPENING));
    }

    /** The response is emitted after the commit; the email goes out later. */
    @Override
    public void sendCollectionReminder(SendCollectionReminderRequest request,
            StreamObserver<SendCollectionReminderResponse> observer) {
        GrpcUnaryHandler.unary(log, REMIND, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            var invoiceId = mapper.toInvoiceId(request.getInvoiceId());
            var sent = reminders.send(request.getCompanyId(), invoiceId, request.getIncludeOverdue(),
                currentAuthorization());
            log.info("{}: companyId={}, invoiceId={}, documents={}", REMIND, request.getCompanyId(), invoiceId,
                sent.documents());
            return mapper.toResponse(sent);
        }, metricsListener(REMIND));
    }

    @Override
    public void getReminderSchedule(GetReminderScheduleRequest request, StreamObserver<ReminderScheduleResponse> observer) {
        GrpcUnaryHandler.unary(log, GET_SCHEDULE, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toResponse(reminders.schedule(request.getCompanyId(), currentAuthorization()));
        }, metricsListener(GET_SCHEDULE));
    }

    @Override
    public void updateReminderSchedule(UpdateReminderScheduleRequest request,
            StreamObserver<ReminderScheduleResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_SCHEDULE, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            var saved = reminders.updateSchedule(request.getCompanyId(), request.getDaysList(), currentAuthorization());
            log.info("{}: companyId={}, days={}", UPDATE_SCHEDULE, request.getCompanyId(), saved.days());
            return mapper.toResponse(saved);
        }, metricsListener(UPDATE_SCHEDULE));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> metricsListener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        };
    }
}
