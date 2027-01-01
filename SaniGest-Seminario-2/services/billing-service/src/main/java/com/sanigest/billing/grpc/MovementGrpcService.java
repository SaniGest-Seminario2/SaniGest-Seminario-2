package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.MovementGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.MovementFacade;
import com.sanigest.contract.billing.v1.AccountBalance;
import com.sanigest.contract.billing.v1.AttachSupportRequest;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.ExportMovementsRequest;
import com.sanigest.contract.billing.v1.GetMovementRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsRequest;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccount;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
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
 * gRPC entry layer of income and expenses. The interceptors already validated the JWT and the calling service; here
 * that JWT is forwarded to User and Company Service. Amounts, third parties, search and notes are never logged.
 */
@Component
public class MovementGrpcService extends MovementServiceGrpc.MovementServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(MovementGrpcService.class);
    private static final String LIST = "ListMovements";
    private static final String GET = "GetMovement";
    private static final String REGISTER = "RegisterMovement";
    private static final String VOID = "VoidMovement";
    private static final String ATTACH = "AttachSupport";
    private static final String GET_SUPPORT = "GetSupport";
    private static final String EXPORT = "ExportMovements";
    private static final String LIST_ACCOUNTS = "ListMoneyAccounts";
    private static final String CREATE_ACCOUNT = "CreateMoneyAccount";
    private static final String UPDATE_ACCOUNT = "UpdateMoneyAccount";
    private static final String LIST_BALANCES = "ListAccountBalances";
    private static final String CASH_FLOW = "GetCashFlow";
    private static final String SET_STARTING_BALANCE = "SetStartingBalance";

    private final MovementGrpcMapper mapper;
    private final MovementFacade movements;
    private final BillingOperationMetrics metrics;

    public MovementGrpcService(MovementGrpcMapper mapper, MovementFacade movements, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.movements = movements;
        this.metrics = metrics;
    }

    @Override
    public void listMovements(ListMovementsRequest request, StreamObserver<ListMovementsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(movements.list(mapper.toQuery(request), currentAuthorization(), mapper::toRow)),
            metricsListener(LIST));
    }

    @Override
    public void getMovement(GetMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toDetail(movements.get(request.getCompanyId(), mapper.toMovementId(request.getMovementId()),
                currentAuthorization()));
        }, metricsListener(GET));
    }

    /** The response is emitted after the commit (or it is the movement already recorded with the same key). */
    @Override
    public void registerMovement(RegisterMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
        GrpcUnaryHandler.unary(log, REGISTER, observer, () -> {
            var command = mapper.toCommand(request);
            var movement = movements.register(command, currentAuthorization());
            log.info("{}: companyId={}, movementId={}", REGISTER, command.companyId(), movement.getId());
            return mapper.toDetail(movement);
        }, metricsListener(REGISTER));
    }

    @Override
    public void voidMovement(VoidMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
        GrpcUnaryHandler.unary(log, VOID, observer, () -> {
            var command = mapper.toCommand(request);
            var movement = movements.voidMovement(command, currentAuthorization());
            log.info("{}: companyId={}, movementId={}", VOID, command.companyId(), command.movementId());
            return mapper.toDetail(movement);
        }, metricsListener(VOID));
    }

    @Override
    public void attachSupport(AttachSupportRequest request, StreamObserver<MovementDetailResponse> observer) {
        GrpcUnaryHandler.unary(log, ATTACH, observer, () -> {
            var command = mapper.toCommand(request);
            var movement = movements.attachSupport(command, currentAuthorization());
            log.info("{}: companyId={}, movementId={}, bytes={}", ATTACH, command.companyId(), command.movementId(),
                command.content().length);
            return mapper.toDetail(movement);
        }, metricsListener(ATTACH));
    }

    @Override
    public void getSupport(GetMovementRequest request, StreamObserver<SupportFile> observer) {
        GrpcUnaryHandler.unary(log, GET_SUPPORT, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toFile(movements.getSupport(request.getCompanyId(),
                mapper.toMovementId(request.getMovementId()),
                currentAuthorization()));
        }, metricsListener(GET_SUPPORT));
    }

    @Override
    public void exportMovements(ExportMovementsRequest request, StreamObserver<MovementExport> observer) {
        GrpcUnaryHandler.unary(log, EXPORT, observer, () -> {
            String language = mapper.toLanguage(request);
            return movements.export(mapper.toQuery(request.getFilter()), currentAuthorization(),
                rows -> mapper.toExport(rows, language));
        }, metricsListener(EXPORT));
    }

    @Override
    public void listMoneyAccounts(ListMoneyAccountsRequest request, StreamObserver<ListMoneyAccountsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST_ACCOUNTS, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toAccounts(movements.listAccounts(request.getCompanyId(), currentAuthorization()));
        }, metricsListener(LIST_ACCOUNTS));
    }

    @Override
    public void createMoneyAccount(CreateMoneyAccountRequest request, StreamObserver<MoneyAccount> observer) {
        GrpcUnaryHandler.unary(log, CREATE_ACCOUNT, observer,
            () -> mapper.toAccount(movements.saveAccount(mapper.toCommand(request), currentAuthorization())),
            metricsListener(CREATE_ACCOUNT));
    }

    @Override
    public void updateMoneyAccount(UpdateMoneyAccountRequest request, StreamObserver<MoneyAccount> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_ACCOUNT, observer,
            () -> mapper.toAccount(movements.saveAccount(mapper.toCommand(request), currentAuthorization())),
            metricsListener(UPDATE_ACCOUNT));
    }

    @Override
    public void listAccountBalances(ListAccountBalancesRequest request,
            StreamObserver<ListAccountBalancesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST_BALANCES, observer, () -> {
            var range = mapper.toRange(request);
            return mapper.toBalances(movements.listBalances(range.companyId(), range.from(), range.to(),
                currentAuthorization()));
        }, metricsListener(LIST_BALANCES));
    }

    @Override
    public void getCashFlow(CashFlowRequest request, StreamObserver<CashFlowResponse> observer) {
        GrpcUnaryHandler.unary(log, CASH_FLOW, observer, () -> {
            var range = mapper.toRange(request);
            return mapper.toCashFlow(movements.cashFlow(range.companyId(), range.from(), range.to(),
                currentAuthorization()));
        }, metricsListener(CASH_FLOW));
    }

    @Override
    public void setStartingBalance(SetStartingBalanceRequest request, StreamObserver<AccountBalance> observer) {
        GrpcUnaryHandler.unary(log, SET_STARTING_BALANCE, observer, () -> {
            var command = mapper.toCommand(request);
            var balance = movements.startWith(command, currentAuthorization());
            log.info("{}: companyId={}, accountId={}", SET_STARTING_BALANCE, command.companyId(), command.accountId());
            return mapper.toBalance(balance);
        }, metricsListener(SET_STARTING_BALANCE));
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
