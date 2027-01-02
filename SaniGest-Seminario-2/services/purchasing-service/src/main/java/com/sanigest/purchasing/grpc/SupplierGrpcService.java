package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersResponse;
import com.sanigest.contract.purchasing.v1.ListSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ListSuppliersResponse;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.contract.purchasing.v1.SupplierServiceGrpc;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.SupplierGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.utils.facade.SupplierFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer. The JWT was already validated by {@code GrpcAuthenticationInterceptor} and the calling service
 * by {@code ServiceAuthenticationInterceptor}; here that same JWT is forwarded to User and Company Service.
 * <p>
 * The request contains contact data: neither it nor its {@code toString()} is ever logged. Only IDs, codes and
 * duration.
 */
@Component
public class SupplierGrpcService extends SupplierServiceGrpc.SupplierServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(SupplierGrpcService.class);
    private static final String CREATE = "CreateSupplier";
    private static final String IMPORT = "ImportSuppliers";
    private static final String LIST = "ListSuppliers";
    private static final String GET = "GetSupplier";
    private static final String UPDATE = "UpdateSupplier";

    private final SupplierGrpcMapper mapper;
    private final SupplierFacade suppliers;
    private final PurchasingOperationMetrics metrics;

    public SupplierGrpcService(SupplierGrpcMapper mapper, SupplierFacade suppliers, PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.suppliers = suppliers;
        this.metrics = metrics;
    }

    /** The response is emitted after the commit. */
    @Override
    public void createSupplier(CreateSupplierRequest request, StreamObserver<SupplierResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            var supplier = suppliers.create(command, "Bearer " + GrpcSecurityContext.getJwt().getTokenValue());
            return mapper.toResponse(supplier);
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(SupplierResponse response, Duration elapsed) {
                metrics.recordSuccess(CREATE, elapsed);
                log.info("CreateSupplier: companyId={}, supplierId={}", response.getCompanyId(), response.getId());
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(CREATE, code, elapsed);
            }
        });
    }

    /** The response is emitted after the commit. */
    @Override
    public void importSuppliers(ImportSuppliersRequest request, StreamObserver<ImportSuppliersResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer, () -> {
            var result = suppliers.importAll(request.getCompanyId(), mapper.toCommands(request),
                request.getValidateOnly(), "Bearer " + GrpcSecurityContext.getJwt().getTokenValue());
            if (!request.getValidateOnly()) {
                log.info("{}: companyId={}, new={}, existing={}", IMPORT, request.getCompanyId(), result.newCount(),
                    result.existing().size());
            }
            return mapper.toResponse(result);
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(ImportSuppliersResponse response, Duration elapsed) {
                metrics.recordSuccess(IMPORT, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(IMPORT, code, elapsed);
            }
        });
    }

    /** The search text may be a phone number or a document: it is not logged. */
    @Override
    public void listSuppliers(ListSuppliersRequest request, StreamObserver<ListSuppliersResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            var page = suppliers.list(query, "Bearer " + GrpcSecurityContext.getJwt().getTokenValue(),
                mapper::toSummary);
            return mapper.toListResponse(page);
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(ListSuppliersResponse response, Duration elapsed) {
                metrics.recordSuccess(LIST, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(LIST, code, elapsed);
            }
        });
    }

    /** Full record, with the version that editing requires. */
    @Override
    public void getSupplier(GetSupplierRequest request, StreamObserver<SupplierResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var supplier = suppliers.get(request.getCompanyId(), mapper.toSupplierId(request.getSupplierId()),
                "Bearer " + GrpcSecurityContext.getJwt().getTokenValue());
            return mapper.toResponse(supplier);
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(SupplierResponse response, Duration elapsed) {
                metrics.recordSuccess(GET, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(GET, code, elapsed);
            }
        });
    }

    /** The response is emitted after the commit. */
    @Override
    public void updateSupplier(UpdateSupplierRequest request, StreamObserver<SupplierResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            var supplier = suppliers.update(command, "Bearer " + GrpcSecurityContext.getJwt().getTokenValue());
            return mapper.toResponse(supplier);
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(SupplierResponse response, Duration elapsed) {
                metrics.recordSuccess(UPDATE, elapsed);
                log.info("UpdateSupplier: companyId={}, supplierId={}", response.getCompanyId(), response.getId());
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(UPDATE, code, elapsed);
            }
        });
    }
}
