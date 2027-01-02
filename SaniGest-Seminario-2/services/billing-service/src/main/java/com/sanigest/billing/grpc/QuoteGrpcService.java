package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.QuoteGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.QuoteFacade;
import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.ConvertQuoteRequest;
import com.sanigest.contract.billing.v1.CreateQuoteRequest;
import com.sanigest.contract.billing.v1.GetQuoteRequest;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteServiceGrpc;
import com.sanigest.contract.billing.v1.UpdateQuoteRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of quotes. The interceptors already validated the JWT and the calling service. Neither the request nor
 * the response is ever logged: they carry customer data and amounts.
 */
@Component
public class QuoteGrpcService extends QuoteServiceGrpc.QuoteServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(QuoteGrpcService.class);

    private final QuoteGrpcMapper mapper;
    private final QuoteFacade quotes;
    private final BillingOperationMetrics metrics;

    public QuoteGrpcService(QuoteGrpcMapper mapper, QuoteFacade quotes, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.quotes = quotes;
        this.metrics = metrics;
    }

    @Override
    public void listQuotes(ListQuotesRequest request, StreamObserver<ListQuotesResponse> observer) {
        unary("ListQuotes", observer,
            () -> mapper.toListResponse(quotes.list(mapper.toQuery(request), currentAuthorization(),
                mapper::toSummary)));
    }

    @Override
    public void getQuote(GetQuoteRequest request, StreamObserver<QuoteResponse> observer) {
        unary("GetQuote", observer, () -> mapper.toResponse(quotes.get(companyId(request.getCompanyId()),
            mapper.toQuoteId(request.getQuoteId()), currentAuthorization())));
    }

    @Override
    public void createQuote(CreateQuoteRequest request, StreamObserver<QuoteResponse> observer) {
        unary("CreateQuote", observer, () -> mapper.toResponse(quotes.create(mapper.toCommand(request.getQuote()),
            mapper.toIdempotencyKey(request.getIdempotencyKey()), currentAuthorization())));
    }

    @Override
    public void updateQuote(UpdateQuoteRequest request, StreamObserver<QuoteResponse> observer) {
        unary("UpdateQuote", observer, () -> mapper.toResponse(quotes.update(mapper.toQuoteId(request.getQuoteId()),
            request.getVersion(), mapper.toCommand(request.getQuote()), currentAuthorization())));
    }

    @Override
    public void changeQuoteStatus(ChangeQuoteStatusRequest request, StreamObserver<QuoteResponse> observer) {
        unary("ChangeQuoteStatus", observer, () -> mapper.toResponse(quotes.changeStatus(
            companyId(request.getCompanyId()), mapper.toQuoteId(request.getQuoteId()), request.getVersion(),
            mapper.toRejected(request), currentAuthorization())));
    }

    @Override
    public void convertQuote(ConvertQuoteRequest request, StreamObserver<QuoteResponse> observer) {
        unary("ConvertQuote", observer, () -> mapper.toResponse(quotes.convert(companyId(request.getCompanyId()),
            mapper.toQuoteId(request.getQuoteId()), request.getVersion(), currentAuthorization())));
    }

    private static long companyId(long value) {
        if (value <= 0) throw CommonErrors.invalidCompanyId();
        return value;
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Supplier<T> call) {
        GrpcUnaryHandler.unary(log, operation, observer, call::get, new GrpcUnaryHandler.Listener<T>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        });
    }
}
