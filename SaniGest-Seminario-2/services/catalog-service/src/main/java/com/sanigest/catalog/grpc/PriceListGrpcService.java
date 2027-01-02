package com.sanigest.catalog.grpc;

import com.sanigest.catalog.mappers.PriceListGrpcMapper;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
import com.sanigest.catalog.utils.facade.PriceListFacade;
import com.sanigest.contract.catalog.v1.AssignPriceListRequest;
import com.sanigest.contract.catalog.v1.AssignPriceListResponse;
import com.sanigest.contract.catalog.v1.CreatePriceListRequest;
import com.sanigest.contract.catalog.v1.GetPriceListRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsResponse;
import com.sanigest.contract.catalog.v1.ListPriceListsRequest;
import com.sanigest.contract.catalog.v1.ListPriceListsResponse;
import com.sanigest.contract.catalog.v1.PriceListResponse;
import com.sanigest.contract.catalog.v1.PriceListServiceGrpc;
import com.sanigest.contract.catalog.v1.ResolvePricesRequest;
import com.sanigest.contract.catalog.v1.ResolvePricesResponse;
import com.sanigest.contract.catalog.v1.UpdatePriceListRequest;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** gRPC entry layer of the price lists. The responses of the writes are emitted after the commit. */
@Component
public class PriceListGrpcService extends PriceListServiceGrpc.PriceListServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PriceListGrpcService.class);
    private static final String LIST = "ListPriceLists";
    private static final String GET = "GetPriceList";
    private static final String CREATE = "CreatePriceList";
    private static final String UPDATE = "UpdatePriceList";
    private static final String IMPORT = "ImportPriceListItems";
    private static final String ASSIGN = "AssignPriceList";
    private static final String RESOLVE = "ResolvePrices";

    private final PriceListGrpcMapper mapper;
    private final PriceListFacade lists;
    private final CatalogOperationMetrics metrics;

    public PriceListGrpcService(PriceListGrpcMapper mapper, PriceListFacade lists, CatalogOperationMetrics metrics) {
        this.mapper = mapper;
        this.lists = lists;
        this.metrics = metrics;
    }

    @Override
    public void listPriceLists(ListPriceListsRequest request, StreamObserver<ListPriceListsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(lists.list(mapper.requireCompanyId(request.getCompanyId()),
                request.getCustomerId().isBlank() ? null : mapper.toCustomerId(request.getCustomerId()), currentAuthorization())),
            metrics.metricsListener(LIST, response -> {}));
    }

    @Override
    public void getPriceList(GetPriceListRequest request, StreamObserver<PriceListResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer,
            () -> mapper.toResponse(lists.get(mapper.requireCompanyId(request.getCompanyId()),
                mapper.toPriceListId(request.getPriceListId()), currentAuthorization())),
            metrics.metricsListener(GET, response -> {}));
    }

    @Override
    public void createPriceList(CreatePriceListRequest request, StreamObserver<PriceListResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer,
            () -> mapper.toResponse(lists.create(mapper.toCommand(request.getCompanyId(), request.getValues()), currentAuthorization())),
            metrics.metricsListener(CREATE, response ->
                log.info("CreatePriceList: companyId={}, priceListId={}", response.getCompanyId(), response.getId())));
    }

    @Override
    public void updatePriceList(UpdatePriceListRequest request, StreamObserver<PriceListResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer,
            () -> mapper.toResponse(lists.update(mapper.toPriceListId(request.getPriceListId()),
                mapper.toCommand(request.getCompanyId(), request.getValues()), request.getVersion(), currentAuthorization())),
            metrics.metricsListener(UPDATE, response ->
                log.info("UpdatePriceList: companyId={}, priceListId={}", response.getCompanyId(), response.getId())));
    }

    @Override
    public void importPriceListItems(ImportPriceListItemsRequest request, StreamObserver<ImportPriceListItemsResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer,
            () -> mapper.toResponse(lists.importItems(mapper.requireCompanyId(request.getCompanyId()),
                mapper.toPriceListId(request.getPriceListId()), mapper.toCommands(request), request.getValidateOnly(), currentAuthorization())),
            metrics.metricsListener(IMPORT, response -> log.info("ImportPriceListItems: companyId={}, priceListId={}, newCount={}",
                request.getCompanyId(), request.getPriceListId(), response.getNewCount())));
    }

    @Override
    public void assignPriceList(AssignPriceListRequest request, StreamObserver<AssignPriceListResponse> observer) {
        GrpcUnaryHandler.unary(log, ASSIGN, observer, () -> {
            lists.assign(mapper.requireCompanyId(request.getCompanyId()), mapper.toCustomerId(request.getCustomerId()),
                mapper.toOptionalPriceListId(request.getPriceListId()), currentAuthorization());
            return AssignPriceListResponse.getDefaultInstance();
        }, metrics.metricsListener(ASSIGN, response -> log.info("AssignPriceList: companyId={}, customerId={}, priceListId={}",
            request.getCompanyId(), request.getCustomerId(), request.getPriceListId())));
    }

    @Override
    public void resolvePrices(ResolvePricesRequest request, StreamObserver<ResolvePricesResponse> observer) {
        GrpcUnaryHandler.unary(log, RESOLVE, observer,
            () -> mapper.toResponse(lists.resolve(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(RESOLVE, response -> {}));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }
}
