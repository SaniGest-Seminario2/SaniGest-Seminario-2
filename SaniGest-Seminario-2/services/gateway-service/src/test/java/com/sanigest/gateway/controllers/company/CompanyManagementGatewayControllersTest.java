package com.sanigest.gateway.controllers.company;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.controllers.invitation.CompanyInvitationManagementGatewayController;
import com.sanigest.gateway.controllers.invitation.InvitationDeclineGatewayController;
import com.sanigest.gateway.controllers.user.MyAccountGatewayController;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * REST endpoints for querying and administering company, members and invitations against a simulated gRPC
 * Company
 * Service: form of the request, forwarding of the Authorization header, correlation, mapping of responses and
 * errors.
 */
class CompanyManagementGatewayControllersTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String USER = "16e6b328-d953-4ebc-a277-c301a0ac182d";
    private static final String MEMBERSHIP = "0f3b5a52-7a7c-4a8e-8a7b-6a3f0c7b1d22";
    private static final String INVITATION = "7b52d0d8-13dc-40a3-a227-784ce970de01";
    private static final Timestamp T0 = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();

    private final List<Message> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedCorrelation = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();
    private final AtomicReference<CompanyRole> responseRole = new AtomicReference<>(CompanyRole.COMPANY_ROLE_CASHIER);

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                receivedCorrelation.add(headers.get(CorrelationId.METADATA_KEY));
                return next.startCall(call, headers);
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(new Backend(), capture)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        var client = new CompanyServiceClient(channel, Duration.ofSeconds(5));
        webClient = WebTestClient.bindToController(new MyAccountGatewayController(client),
                new CompanyContextGatewayController(client), new CompanyMemberGatewayController(client),
                new CompanyInvitationManagementGatewayController(client), new InvitationDeclineGatewayController(client))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    // --- Authentication and form ------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
        "GET, /users/me/companies", "GET, /users/me/invitations", "GET, /companies/10",
        "GET, /companies/10/members/me", "GET, /companies/10/permissions/me", "POST, /companies/10/permissions/check",
        "POST, /companies/10/transfer-ownership", "GET, /companies/10/members", "GET, /companies/10/members/" + USER,
        "PATCH, /companies/10/members/" + USER + "/role", "POST, /companies/10/members/" + USER + "/suspend",
        "POST, /companies/10/members/" + USER + "/reactivate", "DELETE, /companies/10/members/" + USER,
        "GET, /companies/10/invitations", "GET, /companies/10/invitations/" + INVITATION,
        "POST, /companies/10/invitations/" + INVITATION + "/revoke",
        "POST, /companies/10/invitations/" + INVITATION + "/resend",
        "POST, /invitations/" + INVITATION + "/decline"
    })
    void everyEndpointRequiresAuthorizationBeforeReadingTheBodyOrCallingTheService(String method, String uri) {
        webClient.method(HttpMethod.valueOf(method)).uri(uri).contentType(MediaType.APPLICATION_JSON)
            .bodyValue("no-es-json")
            .exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().exists(CorrelationId.HTTP_HEADER)
            .expectBody().jsonPath("$.success").isEqualTo(false).jsonPath("$.message").isEqualTo("Authentication required");
        assertTrue(received.isEmpty());
    }

    @Test
    void pathIdentifiersAreValidatedWithoutCallingTheService() {
        get("/companies/abc/members/me").expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("companyId: Must be a positive ID");
        get("/companies/0/members/not-a-uuid").expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data")
            .isEqualTo("companyId: Must be a positive ID; userId: Must be a valid UUID");
        post("/companies/10/invitations/123/revoke").expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    // --- Authenticated user ------------------------------------------------------------------------------------

    @Test
    void myCompaniesAreMappedAndTheOriginalAuthorizationIsForwarded() {
        get("/users/me/companies").expectStatus().isOk()
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.data[0].companyId").isEqualTo(10)
            .jsonPath("$.data[0].companyName").isEqualTo("Comercial del Caribe")
            .jsonPath("$.data[0].role").isEqualTo("CASHIER")
            .jsonPath("$.data[0].membershipStatus").isEqualTo("SUSPENDED")
            .jsonPath("$.data[0].language").isEqualTo("en-US")
            .jsonPath("$.data[0].joinedAt").isEqualTo("2026-12-14T14:00:00Z");
        assertEquals(List.of(TOKEN), receivedAuthorization);
        assertInstanceOf(ListMyCompaniesRequest.class, received.get(0));
    }

    @Test
    void myInvitationsNeverExposeTokens() {
        get("/users/me/invitations").expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data[0].invitationId").isEqualTo(INVITATION)
            .jsonPath("$.data[0].role").isEqualTo("CASHIER")
            .jsonPath("$.data[0].token").doesNotExist();
    }

    // --- Active company ---------------------------------------------------------------------------------------

    @Test
    void companyMembershipAndPermissions() {
        get("/companies/10").expectStatus().isOk().expectBody().jsonPath("$.data.id").isEqualTo(10)
            .jsonPath("$.data.ownerId").isEqualTo(USER);
        get("/companies/10/members/me").expectStatus().isOk().expectBody()
            .jsonPath("$.data.userId").isEqualTo(USER).jsonPath("$.data.status").isEqualTo("ACTIVE");
        get("/companies/10/permissions/me").expectStatus().isOk().expectBody()
            .jsonPath("$.data.permissions[0]").isEqualTo("COMPANY_READ");
        assertEquals(10L, ((GetMyPermissionsRequest) received.get(2)).getCompanyId());
    }

    @Test
    void checkPermissionsValidatesTheBodyShape() {
        webClient.post().uri("/companies/10/permissions/check").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("permissions", List.of("COMPANY_READ", "MEMBERS_REMOVE")))
            .exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.allowed").isEqualTo(false)
            .jsonPath("$.data.role").isEqualTo("CASHIER")
            .jsonPath("$.data.decisions.COMPANY_READ").isEqualTo(true)
            .jsonPath("$.data.decisions.MEMBERS_REMOVE").isEqualTo(false);
        assertEquals(List.of("COMPANY_READ", "MEMBERS_REMOVE"), ((CheckPermissionsRequest) received.get(0)).getPermissionsList());

        var tooMany = IntStream.range(0, 51).mapToObj(index -> "P" + index).toList();
        for (Object body : List.of(Map.of("permissions", List.of()), Map.of("permissions", tooMany),
                Map.of("permissions", List.of(1)), Map.of("permissions", List.of("A"), "role", "OWNER"))) {
            webClient.post().uri("/companies/10/permissions/check").header("Authorization", TOKEN)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.message").isEqualTo("Validation error");
        }
        webClient.post().uri("/companies/10/permissions/check").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue("[1,2]")
            .exchange().expectStatus().isBadRequest();
        webClient.post().uri("/companies/10/permissions/check").header("Authorization", TOKEN)
            .contentType(MediaType.TEXT_PLAIN).bodyValue("x")
            .exchange().expectStatus().isEqualTo(415);
        assertEquals(1, received.size());
    }

    @Test
    void permissionCheckWithoutActiveMembershipHasNoRole() {
        responseRole.set(CompanyRole.COMPANY_ROLE_UNSPECIFIED);
        webClient.post().uri("/companies/10/permissions/check").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("permissions", List.of("COMPANY_READ")))
            .exchange().expectStatus().isOk().expectBody().jsonPath("$.data.role").doesNotExist();
    }

    @Test
    void transferOwnership() {
        webClient.post().uri("/companies/10/transfer-ownership").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("newOwnerUserId", USER.toUpperCase()))
            .exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Ownership transferred")
            .jsonPath("$.data.previousOwner.role").isEqualTo("CASHIER")
            .jsonPath("$.data.newOwner.userId").isEqualTo(USER);
        assertEquals(USER, ((TransferOwnershipRequest) received.get(0)).getNewOwnerUserId(), "Canonical UUID");

        webClient.post().uri("/companies/10/transfer-ownership").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("newOwnerUserId", "x", "extra", 1))
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("newOwnerUserId: Must be a valid UUID; extra: Field not allowed");
        webClient.post().uri("/companies/10/transfer-ownership").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of())
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("newOwnerUserId: Required");
        assertEquals(1, received.size());
    }

    // --- Members -------------------------------------------------------------------------------------------

    @Test
    void listMembersMapsQueryParametersAndPagination() {
        get("/companies/10/members?page=2&size=5&status=SUSPENDED&role=CASHIER&q=ana").expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.items[0].membershipId").isEqualTo(MEMBERSHIP)
            .jsonPath("$.data.items[0].firstName").isEqualTo("Ana")
            .jsonPath("$.data.items[0].lastName").isEqualTo("Pérez")
            .jsonPath("$.data.items[0].email").isEqualTo("ana@pyme.do")
            .jsonPath("$.data.page").isEqualTo(2)
            .jsonPath("$.data.size").isEqualTo(5)
            .jsonPath("$.data.totalElements").isEqualTo(11)
            .jsonPath("$.data.totalPages").isEqualTo(3);
        var request = (ListMembersRequest) received.get(0);
        assertEquals(2, request.getPage());
        assertEquals(5, request.getSize());
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED, request.getStatus());
        assertEquals(CompanyRole.COMPANY_ROLE_CASHIER, request.getRole());
        assertEquals("ana", request.getQuery());

        get("/companies/10/members").expectStatus().isOk();
        var defaults = (ListMembersRequest) received.get(1);
        assertEquals("", defaults.getQuery());
        assertEquals(0, defaults.getSize(), "0 = the service's default size");
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED, defaults.getStatus());
    }

    @Test
    void listMembersRejectsTooLongSearchText() {
        get("/companies/10/members?q=" + "x".repeat(101)).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("q: Must be 100 characters or fewer");
        assertTrue(received.isEmpty());
    }

    @Test
    void listMembersRejectsInvalidParametersTogether() {
        get("/companies/10/members?page=-1&size=101&status=active&role=GOD").expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo(
                "page: Must be a whole number between 0 and 10000; size: Must be a whole number between 1 and 100; status: Value not allowed. Values: ACTIVE, SUSPENDED, INACTIVE; role: Value not allowed. Values: OWNER, ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER");
        assertTrue(received.isEmpty());
    }

    @Test
    void memberActionsCallTheirRpc() {
        get("/companies/10/members/" + USER).expectStatus().isOk();
        post("/companies/10/members/" + USER + "/suspend").expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Member suspended");
        post("/companies/10/members/" + USER + "/reactivate").expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Member reactivated");
        webClient.delete().uri("/companies/10/members/" + USER).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Member removed");

        assertEquals(List.of("GetMemberRequest", "suspend", "reactivate", "remove"), calls);
    }

    @Test
    void updateRoleValidatesTheBody() {
        webClient.patch().uri("/companies/10/members/" + USER + "/role").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("role", "BILLER"))
            .exchange().expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Role updated");
        var request = (UpdateMemberRoleRequest) received.get(0);
        assertEquals(CompanyRole.COMPANY_ROLE_BILLER, request.getRole());
        assertEquals(USER, request.getUserId());

        webClient.patch().uri("/companies/10/members/" + USER + "/role").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("role", "biller", "status", "ACTIVE"))
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo(
                "role: Value not allowed. Values: OWNER, ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER; status: Field not allowed");
        webClient.patch().uri("/companies/10/members/" + USER + "/role").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("role", 3))
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("role: Must be text");
        assertEquals(1, received.size());
    }

    // --- Invitations ------------------------------------------------------------------------------------------

    @Test
    void invitationListGetRevokeAndResend() {
        get("/companies/10/invitations?status=EXPIRED&role=VIEWER&email=a@example.com&sort=expiresAt,asc&size=10")
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].id").isEqualTo(INVITATION)
            .jsonPath("$.data.items[0].resendCount").isEqualTo(2)
            .jsonPath("$.data.items[0].acceptedBy").doesNotExist()
            .jsonPath("$.data.items[0].tokenHash").doesNotExist();
        var list = (ListInvitationsRequest) received.get(0);
        assertEquals(InvitationStatus.INVITATION_STATUS_EXPIRED, list.getStatus());
        assertEquals(InvitationSort.INVITATION_SORT_EXPIRES_AT_ASC, list.getSort());
        assertEquals("a@example.com", list.getEmail());

        get("/companies/10/invitations/" + INVITATION).expectStatus().isOk();
        post("/companies/10/invitations/" + INVITATION + "/revoke").expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Invitation revoked");
        post("/companies/10/invitations/" + INVITATION + "/resend").expectStatus().isAccepted()
            .expectBody().jsonPath("$.message").isEqualTo("Invitation resent");

        get("/companies/10/invitations?sort=name,asc").expectStatus().isBadRequest();
        assertEquals(4, received.size());
    }

    // --- Errors and correlation ---------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
        "PERMISSION_DENIED, 403", "NOT_FOUND, 404", "RESOURCE_EXHAUSTED, 429", "ALREADY_EXISTS, 409",
        "INVALID_ARGUMENT, 400", "UNAUTHENTICATED, 401", "UNAVAILABLE, 503"
    })
    void grpcErrorsAreMappedToHttp(Status.Code code, int http) {
        failWith.set(Status.fromCode(code).withDescription("Mensaje del servicio"));
        post("/companies/10/invitations/" + INVITATION + "/resend").expectStatus().isEqualTo(http)
            .expectBody().jsonPath("$.success").isEqualTo(false);
    }

    // --- Declined by the recipient -----------------------------------------------------------------------------

    @Test
    void recipientDeclinesWithoutBodyAndOnlyMetadataIsReturned() {
        post("/invitations/" + INVITATION + "/decline").expectStatus().isOk()
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Invitation declined")
            .jsonPath("$.data.invitationId").isEqualTo(INVITATION)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.status").isEqualTo("DECLINED")
            .jsonPath("$.data.declinedAt").isEqualTo("2026-12-14T14:00:00Z")
            .jsonPath("$.data.email").doesNotExist()
            .jsonPath("$.data.token").doesNotExist();
        assertEquals(INVITATION, ((DeclineInvitationRequest) received.get(0)).getInvitationId());
        assertEquals(List.of(TOKEN), receivedAuthorization);
    }

    @Test
    void declineValidatesTheInvitationIdAndMapsServiceErrors() {
        post("/invitations/no-es-uuid/decline").expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("invitationId: Must be a valid UUID");
        assertTrue(received.isEmpty());

        failWith.set(Status.PERMISSION_DENIED.withDescription("The invitation is not valid or belongs to another account"));
        post("/invitations/" + INVITATION + "/decline").expectStatus().isForbidden();
        failWith.set(Status.INVALID_ARGUMENT.withDescription("The invitation was already accepted"));
        post("/invitations/" + INVITATION + "/decline").expectStatus().isBadRequest();
    }

    @Test
    void internalErrorsAndUnknownResponseValuesAreMasked() {
        failWith.set(Status.INTERNAL.withDescription("org.postgresql.util.PSQLException: detalle interno"));
        get("/companies/10/members/me").expectStatus().isEqualTo(500)
            .expectBody().jsonPath("$.data").value(data -> assertFalse(String.valueOf(data).contains("PSQL")));

        failWith.set(null);
        responseRole.set(CompanyRole.UNRECOGNIZED);
        get("/companies/10/members/me").expectStatus().isEqualTo(500)
            .expectBody().jsonPath("$.success").isEqualTo(false);
        assertEquals(2, received.size(), "The second response did arrive: the 500 comes from the Gateway's mapping");
    }

    @Test
    void correlationIdIsPropagatedOrRegeneratedWhenUnsafe() {
        webClient.get().uri("/companies/10").header("Authorization", TOKEN)
            .header(CorrelationId.HTTP_HEADER, "req-12345678")
            .exchange().expectStatus().isOk().expectHeader().valueEquals(CorrelationId.HTTP_HEADER, "req-12345678");
        assertEquals("req-12345678", receivedCorrelation.get(0));

        var unsafe = webClient.get().uri("/companies/10").header("Authorization", TOKEN)
            .header(CorrelationId.HTTP_HEADER, "x\r\nset-cookie: a=b")
            .exchange().expectStatus().isOk().returnResult(String.class).getResponseHeaders()
            .getFirst(CorrelationId.HTTP_HEADER);
        assertTrue(CorrelationId.isValid(unsafe));
        assertEquals(unsafe, receivedCorrelation.get(1));
    }

    // --- Utilities ------------------------------------------------------------------------------------------

    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

    private WebTestClient.ResponseSpec get(String uri) {
        return webClient.get().uri(uri).header("Authorization", TOKEN).exchange();
    }

    private WebTestClient.ResponseSpec post(String uri) {
        return webClient.post().uri(uri).header("Authorization", TOKEN).exchange();
    }

    private MembershipResponse membership() {
        var builder = MembershipResponse.newBuilder().setUpdatedAt(T0).setMembershipId(MEMBERSHIP).setCompanyId(10).setUserId(USER)
            .setStatus(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE).setJoinedAt(T0);
        // Enum number that this Gateway does not know (a newer contract in the service).
        return (responseRole.get() == CompanyRole.UNRECOGNIZED ? builder.setRoleValue(99) : builder.setRole(responseRole.get()))
            .build();
    }

    private CompanyInvitationResponse invitation() {
        return CompanyInvitationResponse.newBuilder().setId(INVITATION).setCompanyId(10).setEmail("a@example.com")
            .setRole(CompanyRole.COMPANY_ROLE_VIEWER).setStatus(InvitationStatus.INVITATION_STATUS_EXPIRED)
            .setInvitedBy(USER).setCreatedAt(T0).setUpdatedAt(T0).setExpiresAt(T0).setResendCount(2).setLastSentAt(T0).build();
    }

    private static PageInfo page(int page, int size) {
        return PageInfo.newBuilder().setPage(page).setSize(size == 0 ? 20 : size).setTotalElements(11).setTotalPages(3).build();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {

        private <T> void reply(Message request, StreamObserver<T> observer, T response) {
            received.add(request);
            var failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override public void getCompany(GetCompanyRequest request, StreamObserver<CompanyResponse> other) {
            reply(request, other, CompanyResponse.newBuilder().setId(request.getCompanyId())
                .setName("Comercial del Caribe").setOwnerId(USER)
                .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("COMERCIO").build());
        }

        @Override public void listMyCompanies(ListMyCompaniesRequest request,
            StreamObserver<ListMyCompaniesResponse> other) {
            reply(request, other, ListMyCompaniesResponse.newBuilder()
                .addCompanies(MyCompany.newBuilder().setCompanyId(10)
                .setCompanyName("Comercial del Caribe").setMembershipId(MEMBERSHIP).setRole(CompanyRole.COMPANY_ROLE_CASHIER)
                .setMembershipStatus(MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED).setJoinedAt(T0)
                .setLanguage("en-US")).build());
        }

        @Override public void getMyMembership(GetMyMembershipRequest request,
            StreamObserver<MembershipResponse> other) {
            reply(request, other, membership());
        }

        @Override public void getMyPermissions(GetMyPermissionsRequest request,
            StreamObserver<EffectivePermissionsResponse> other) {
            reply(request, other, EffectivePermissionsResponse.newBuilder().setCompanyId(request.getCompanyId())
                .setMembershipId(MEMBERSHIP)
                .setRole(CompanyRole.COMPANY_ROLE_CASHIER).addPermissions("COMPANY_READ").build());
        }

        @Override public void checkPermissions(CheckPermissionsRequest request,
            StreamObserver<CheckPermissionsResponse> other) {
            var response = CheckPermissionsResponse.newBuilder().setAllowed(false).setRole(responseRole.get());
            request.getPermissionsList().forEach(permission -> response.addDecisions(
                PermissionDecision.newBuilder().setPermission(permission)
                .setAllowed(permission.equals("COMPANY_READ"))));
            reply(request, other, response.build());
        }

        @Override public void transferOwnership(TransferOwnershipRequest request,
            StreamObserver<TransferOwnershipResponse> other) {
            reply(request, other, TransferOwnershipResponse.newBuilder().setCompanyId(request.getCompanyId())
                .setPreviousOwner(membership()).setNewOwner(membership()).build());
        }

        @Override public void listMembers(ListMembersRequest request, StreamObserver<ListMembersResponse> other) {
            reply(request, other, ListMembersResponse.newBuilder()
                .addMembers(membership().toBuilder().setFirstName("Ana").setLastName("Pérez").setEmail("ana@pyme.do"))
                .setPage(page(request.getPage(), request.getSize())).build());
        }

        @Override public void getMember(GetMemberRequest request, StreamObserver<MembershipResponse> other) {
            calls.add("GetMemberRequest");
            reply(request, other, membership());
        }

        @Override public void updateMemberRole(UpdateMemberRoleRequest request,
            StreamObserver<MembershipResponse> other) {
            reply(request, other, membership());
        }

        @Override public void suspendMember(MemberActionRequest request, StreamObserver<MembershipResponse> other) {
            calls.add("suspend");
            reply(request, other, membership());
        }

        @Override public void reactivateMember(MemberActionRequest request, StreamObserver<MembershipResponse> other) {
            calls.add("reactivate");
            reply(request, other, membership());
        }

        @Override public void removeMember(MemberActionRequest request, StreamObserver<MembershipResponse> other) {
            calls.add("remove");
            reply(request, other, membership());
        }

        @Override public void listInvitations(ListInvitationsRequest request,
            StreamObserver<ListInvitationsResponse> other) {
            reply(request, other, ListInvitationsResponse.newBuilder().addInvitations(invitation())
                .setPage(page(request.getPage(), request.getSize())).build());
        }

        @Override public void getInvitation(GetInvitationRequest request,
            StreamObserver<CompanyInvitationResponse> other) {
            reply(request, other, invitation());
        }

        @Override public void revokeInvitation(RevokeInvitationRequest request,
            StreamObserver<CompanyInvitationResponse> other) {
            reply(request, other, invitation());
        }

        @Override public void declineInvitation(DeclineInvitationRequest request,
            StreamObserver<DeclineInvitationResponse> other) {
            reply(request, other, DeclineInvitationResponse.newBuilder().setInvitationId(request.getInvitationId())
                .setCompanyId(10)
                .setInvitationStatus(InvitationStatus.INVITATION_STATUS_DECLINED).setDeclinedAt(T0).build());
        }

        @Override public void resendInvitation(ResendInvitationRequest request,
            StreamObserver<CompanyInvitationResponse> other) {
            reply(request, other, invitation());
        }

        @Override public void listMyInvitations(ListMyInvitationsRequest request,
            StreamObserver<ListMyInvitationsResponse> other) {
            reply(request, other, ListMyInvitationsResponse.newBuilder().addInvitations(MyInvitation.newBuilder()
                .setInvitationId(INVITATION).setCompanyId(10).setCompanyName("Comercial del Caribe")
                .setRole(CompanyRole.COMPANY_ROLE_CASHIER).setCreatedAt(T0).setExpiresAt(T0)).build());
        }
    }
}
