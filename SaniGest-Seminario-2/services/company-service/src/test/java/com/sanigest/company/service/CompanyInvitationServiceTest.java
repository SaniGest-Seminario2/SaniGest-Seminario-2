package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

import com.sanigest.company.config.properties.CompanyEventProperties;
import com.sanigest.company.config.properties.InvitationEncryptionProperties;
import com.sanigest.company.config.properties.InvitationProperties;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.lang.reflect.Field;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

class CompanyInvitationServiceTest {

    private static final long COMPANY_ID = 1L;
    private static final long OTHER_COMPANY_ID = 2L;
    private static final UUID ACTOR = UUID.fromString("88c969a5-0c6e-483a-a4ae-e92222c1be91");
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final CurrentUserIdentity IDENTITY = new CurrentUserIdentity(ACTOR, "owner@example.com", true);

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyInvitationRepository invitations = mock(CompanyInvitationRepository.class);
    private final CompanyMembershipRepository memberships = mock(CompanyMembershipRepository.class);
    private final InvitationTokenGenerator tokens = spy(new InvitationTokenGenerator());
    private final Company company = mock(Company.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final AuditService audit = mock(AuditService.class);
    private final CompanySettingsRepository settings = mock(CompanySettingsRepository.class);

    /** TEST ONLY key (bytes 0..31). */
    static final String TEST_KEY_BASE64 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private final ConfiguredInvitationEncryptionKeyProvider keys = new ConfiguredInvitationEncryptionKeyProvider(
        new InvitationEncryptionProperties("test-key-v1", TEST_KEY_BASE64));
    private final InvitationTokenEncryptionService encryption = spy(new InvitationTokenEncryptionService(keys));

    private final CompanyInvitationService service = new CompanyInvitationService(
        companies, invitations, new CompanyAuthorizationService(memberships,
            org.mockito.Mockito.mock(SubscriptionAccessService.class),
            org.mockito.Mockito.mock(com.sanigest.company.repository.CompanyModuleSwitchRepository.class)),
        org.mockito.Mockito.mock(SubscriptionAccessService.class), new CompanyRoleDelegationPolicy(),
        tokens, new InvitationProperties(Duration.ofHours(48)),
        new InvitationDeliveryOutbox(encryption, outbox,
            new CompanyEventProperties("company.invitation.delivery.v1", "company.subscription-notifications.v1"), settings),
        audit, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(company.getId()).thenReturn(COMPANY_ID);
        when(company.getName()).thenReturn("Comercial del Caribe");
        when(companies.findById(COMPANY_ID)).thenReturn(Optional.of(company));
        when(invitations.saveAndFlush(any())).thenAnswer(call -> {
            CompanyInvitation invitation = call.getArgument(0);
            if (invitation.getId() == null) {
                ReflectionTestUtils.setField(invitation, "id", UUID.randomUUID());
            }
            return invitation;
        });
    }

    // --- Valid cases ---

    @Test
    void ownerCreatesValidInvitation() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        var result = service.createInvitation(command("nuevo@example.com", CompanyRole.CASHIER), IDENTITY);

        var saved = savedInvitation();
        var metadata = result;
        assertEquals(InvitationStatus.PENDING, saved.getStatus());
        assertSame(company, saved.getCompany());
        assertEquals(CompanyRole.CASHIER, saved.getRole());
        assertEquals(ACTOR, saved.getInvitedBy());
        assertEquals(NOW, saved.getCreatedAt());
        assertEquals(NOW.plus(Duration.ofHours(48)), saved.getExpiresAt());
        assertEquals(saved.getId(), metadata.invitationId());
        assertEquals(COMPANY_ID, metadata.companyId());
        assertEquals("nuevo@example.com", metadata.email());
        assertEquals(InvitationStatus.PENDING, metadata.status());
        assertEquals(ACTOR, metadata.invitedBy());
        assertEquals(NOW, metadata.createdAt());
        assertEquals(NOW.plus(Duration.ofHours(48)), metadata.expiresAt());
    }

    @Test
    void adminInvitesCashier() {
        givenMembership(COMPANY_ID, CompanyRole.ADMIN, MembershipStatus.ACTIVE);
        var result = service.createInvitation(command("cajero@example.com", CompanyRole.CASHIER), IDENTITY);
        assertEquals(CompanyRole.CASHIER, result.role());
    }

    @Test
    void ownerInvitesAdmin() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var result = service.createInvitation(command("admin@example.com", CompanyRole.ADMIN), IDENTITY);
        assertEquals(CompanyRole.ADMIN, result.role());
    }

    // --- Authorization and delegation ---

    @Test
    void adminCannotInviteAdmin() {
        givenMembership(COMPANY_ID, CompanyRole.ADMIN, MembershipStatus.ACTIVE);
        assertRejected(ErrorCode.PERMISSION_DENIED, command("otro-admin@example.com", CompanyRole.ADMIN));
        assertNothingQueriedOrGenerated();
    }

    @Test
    void ownerRoleIsNeverInvitable() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        assertRejected(ErrorCode.INVALID_ARGUMENT, command("otro-owner@example.com", CompanyRole.OWNER));
        assertNothingQueriedOrGenerated();
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = {"BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER"})
    void rolesWithoutMembersInviteAreDenied(CompanyRole actorRole) {
        givenMembership(COMPANY_ID, actorRole, MembershipStatus.ACTIVE);
        var exception = assertRejected(ErrorCode.PERMISSION_DENIED, command("x@example.com", CompanyRole.VIEWER));
        assertEquals("No permission for this operation in the company", exception.getMessage());
        assertNothingQueriedOrGenerated();
    }

    @Test
    void actorWithoutMembershipIsDenied() {
        var exception = assertRejected(ErrorCode.PERMISSION_DENIED, command("x@example.com", CompanyRole.VIEWER));
        assertEquals("No permission for this operation in the company", exception.getMessage());
        assertNothingQueriedOrGenerated();
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"SUSPENDED", "INACTIVE"})
    void nonActiveMembershipIsDenied(MembershipStatus status) {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, status);
        assertRejected(ErrorCode.PERMISSION_DENIED, command("x@example.com", CompanyRole.VIEWER));
        assertNothingQueriedOrGenerated();
    }

    @Test
    void ownerOfOneCompanyCannotInviteInAnother() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        assertRejected(ErrorCode.PERMISSION_DENIED,
            new CreateCompanyInvitationCommand(OTHER_COMPANY_ID, "x@example.com", CompanyRole.VIEWER));
        verify(memberships).findActiveByCompanyIdAndUserId(OTHER_COMPANY_ID, ACTOR);
        assertNothingQueriedOrGenerated();
    }

    @Test
    void unauthenticatedActorIsRejected() {
        var exception = assertThrows(ServiceException.class,
            () -> service.createInvitation(command("x@example.com", CompanyRole.VIEWER), null));
        assertEquals(ErrorCode.UNAUTHENTICATED, exception.getCode());
        verifyNoInteractions(memberships);
    }

    @Test
    void actorWithUnverifiedEmailIsRejected() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var exception = assertThrows(ServiceException.class, () -> service.createInvitation(
            command("x@example.com", CompanyRole.VIEWER), new CurrentUserIdentity(ACTOR, "owner@example.com", false)));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        verifyNoInteractions(memberships);
    }

    // --- Request validation ---

    @ParameterizedTest
    @ValueSource(strings = {"no-es-correo", "a@b", "@example.com", "dos@@example.com"})
    void rejectsInvalidEmail(String email) {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        assertRejected(ErrorCode.INVALID_ARGUMENT, command(email, CompanyRole.VIEWER));
        assertNothingQueriedOrGenerated();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void rejectsMissingEmail(String email) {
        assertRejected(ErrorCode.INVALID_ARGUMENT, command(email, CompanyRole.VIEWER));
        verifyNoInteractions(memberships);
    }

    @Test
    void rejectsTooLongEmail() {
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(58) + ".com";
        assertRejected(ErrorCode.INVALID_ARGUMENT, command(email, CompanyRole.VIEWER));
    }

    @Test
    void rejectsInvalidCompanyIdNullRoleAndNullCommand() {
        assertRejected(ErrorCode.INVALID_ARGUMENT, new CreateCompanyInvitationCommand(0L, "x@example.com", CompanyRole.VIEWER));
        assertRejected(ErrorCode.INVALID_ARGUMENT, new CreateCompanyInvitationCommand(null, "x@example.com", CompanyRole.VIEWER));
        assertRejected(ErrorCode.INVALID_ARGUMENT, command("x@example.com", null));
        assertRejected(ErrorCode.INVALID_ARGUMENT, null);
        verifyNoInteractions(memberships);
    }

    @Test
    void normalizesRecipientEmail() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        var result = service.createInvitation(command("  Juan.Perez+Ventas@Example.COM ", CompanyRole.VIEWER), IDENTITY);

        assertEquals("juan.perez+ventas@example.com", result.email());
        verify(invitations).findByCompanyIdAndEmailAndStatus(COMPANY_ID, "juan.perez+ventas@example.com", InvitationStatus.PENDING);
    }

    @Test
    void rejectsSelfInvitationIgnoringCase() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var exception = assertRejected(ErrorCode.INVALID_ARGUMENT, command(" OWNER@Example.com", CompanyRole.VIEWER));
        assertEquals(InvitationErrors.SELF_INVITATION, exception.getMessage());
        verify(tokens, never()).generate();
        verify(invitations, never()).saveAndFlush(any());
    }

    @Test
    void missingCompanyForAuthorizedActorIsNotFound() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        when(companies.findById(COMPANY_ID)).thenReturn(Optional.empty());
        assertRejected(ErrorCode.NOT_FOUND, command("x@example.com", CompanyRole.VIEWER));
        verify(tokens, never()).generate();
    }

    // --- Pending invitations ---

    @Test
    void rejectsWhenCurrentPendingInvitationExists() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var existing = pending("x@example.com", NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(47)));
        givenPending("x@example.com", existing);

        var exception = assertRejected(ErrorCode.ALREADY_EXISTS, command("x@example.com", CompanyRole.VIEWER));

        assertEquals(InvitationErrors.PENDING_EXISTS, exception.getMessage());
        assertEquals(InvitationStatus.PENDING, existing.getStatus());
        assertEquals(NOW.plus(Duration.ofHours(47)), existing.getExpiresAt());
        verify(tokens, never()).generate();
        verify(invitations, never()).saveAndFlush(any());
    }

    @Test
    void expiresOverduePendingInvitationBeforeInsertingNewOne() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var overdue = pending("x@example.com", NOW.minus(Duration.ofDays(3)), NOW);
        givenPending("x@example.com", overdue);

        var result = service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY);

        assertEquals(InvitationStatus.EXPIRED, overdue.getStatus());
        var inOrder = inOrder(invitations, tokens);
        inOrder.verify(invitations).saveAndFlush(overdue);
        inOrder.verify(tokens).generate();
        inOrder.verify(invitations).saveAndFlush(argThat(companyInvitation -> companyInvitation != overdue));
        assertNotEquals(overdue.getTokenHash(), recoveredTokenHash());
        assertEquals(InvitationStatus.PENDING, result.status());
    }

    @Test
    void createsNewInvitationWhenOnlyTerminalHistoryExists() {
        // REVOKED, EXPIRED and ACCEPTED do not appear in the PENDING search: they do not block.
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        when(invitations.findByCompanyIdAndEmailAndStatus(any(), any(), any())).thenReturn(Optional.empty());

        var result = service.createInvitation(command("historial@example.com", CompanyRole.VIEWER), IDENTITY);

        assertEquals(InvitationStatus.PENDING, result.status());
        verify(invitations).findByCompanyIdAndEmailAndStatus(COMPANY_ID, "historial@example.com", InvitationStatus.PENDING);
        verify(invitations, times(1)).saveAndFlush(any());
    }

    // --- Token ---

    @Test
    void generatesTokenOnlyAfterAuthorizationAndDuplicateChecks() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY);

        var inOrder = inOrder(memberships, invitations, tokens);
        inOrder.verify(memberships).findActiveByCompanyIdAndUserId(COMPANY_ID, ACTOR);
        inOrder.verify(invitations).findByCompanyIdAndEmailAndStatus(COMPANY_ID, "x@example.com", InvitationStatus.PENDING);
        inOrder.verify(tokens).generate();
        inOrder.verify(invitations).saveAndFlush(any());
        verify(tokens, times(1)).generate();
    }

    @Test
    void persistsOnlyTheHashOfTheGeneratedToken() throws Exception {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY);

        var saved = savedInvitation();
        String raw = decryptAppendedToken();
        assertEquals(tokens.hash(raw), saved.getTokenHash());
        assertTrue(tokens.matches(raw, saved.getTokenHash()));
        for (Field field : CompanyInvitation.class.getDeclaredFields()) {
            field.setAccessible(true);
            assertNotEquals(raw, String.valueOf(field.get(saved)), field.getName());
        }
    }

    @Test
    void resultCarriesNoSecretMaterialAndDoesNotPrintEmail() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        CreatedCompanyInvitation result = service.createInvitation(command("privado@example.com", CompanyRole.VIEWER), IDENTITY);

        var components = Arrays.stream(CreatedCompanyInvitation.class.getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName).toList();
        assertEquals(List.of("invitationId", "companyId", "email", "role", "status", "invitedBy", "createdAt", "expiresAt"),
            components);
        String text = result.toString();
        assertFalse(text.contains(decryptAppendedToken()));
        assertFalse(text.contains(savedInvitation().getTokenHash()));
        assertFalse(text.contains("privado@example.com"));
        assertFalse(command("privado@example.com", CompanyRole.VIEWER).toString().contains("privado@example.com"));
    }

    // --- Persistence errors ---

    @Test
    void mapsOnlyThePendingInvitationConflictToAlreadyExists() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        doThrow(integrityViolation("uk_company_invitations_pending_email")).when(invitations).saveAndFlush(any());

        var exception = assertRejected(ErrorCode.ALREADY_EXISTS, command("x@example.com", CompanyRole.VIEWER));
        assertEquals(InvitationErrors.PENDING_EXISTS, exception.getMessage());
        assertFalse(exception.getMessage().contains("uk_"));
    }

    @Test
    void otherIntegrityViolationsAreNotDisguisedAsConflicts() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var violation = integrityViolation("uk_company_invitations_token_hash");
        doThrow(violation).when(invitations).saveAndFlush(any());

        var thrown = assertThrows(DataIntegrityViolationException.class,
            () -> service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY));
        assertSame(violation, thrown);
    }

    @Test
    void unexpectedPersistenceErrorsPropagate() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        doThrow(new DataAccessResourceFailureException("db down")).when(invitations).saveAndFlush(any());

        assertThrows(DataAccessResourceFailureException.class,
            () -> service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY));
    }

    @Test
    void concurrentModificationOfOverdueInvitationIsAConflict() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var overdue = pending("x@example.com", NOW.minus(Duration.ofDays(3)), NOW.minusSeconds(1));
        givenPending("x@example.com", overdue);
        doThrow(new ObjectOptimisticLockingFailureException(CompanyInvitation.class, overdue.getId()))
            .when(invitations).saveAndFlush(overdue);

        var exception = assertRejected(ErrorCode.ALREADY_EXISTS, command("x@example.com", CompanyRole.VIEWER));
        assertEquals(InvitationErrors.CONCURRENT_CHANGE, exception.getMessage());
        verify(tokens, never()).generate();
    }

    // --- What the service does not do ---

    @Test
    void createsNoMembershipsUsersOrEvents() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY);

        // Only a read of the actor's membership.
        verify(memberships).findActiveByCompanyIdAndUserId(COMPANY_ID, ACTOR);
        verifyNoMoreInteractions(memberships);

        // Its only dependencies: no User Service, membership repository or event publishers.
        // The event goes out through InvitationDeliveryOutbox (transactional outbox only) and the audit through
        // AuditService.
        var dependencies = Arrays.stream(CompanyInvitationService.class.getConstructors()[0].getParameterTypes())
            .map(Class::getSimpleName).sorted().toList();
        assertEquals(List.of("AuditService", "Clock", "CompanyAuthorizationService", "CompanyInvitationRepository",
            "CompanyRepository", "CompanyRoleDelegationPolicy", "InvitationDeliveryOutbox", "InvitationProperties",
            "InvitationTokenGenerator", "SubscriptionAccessService"), dependencies);
        var outboxDependencies = Arrays.stream(InvitationDeliveryOutbox.class.getConstructors()[0].getParameterTypes())
            .map(Class::getSimpleName).sorted().toList();
        assertEquals(List.of("CompanyEventProperties", "CompanySettingsRepository", "InvitationTokenEncryptionService",
            "OutboxWriter"), outboxDependencies);
    }

    // --- Outbox ---

    @Test
    void theInvitationTravelsInTheLanguageOfTheCompanySettings() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        when(settings.languageOf(any(Company.class))).thenReturn("en-US");

        service.createInvitation(command("nuevo@example.com", CompanyRole.CASHIER), IDENTITY);

        var captor = org.mockito.ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).append(captor.capture());
        var event = (com.sanigest.contract.company.event.CompanyInvitationCreatedEvent) captor.getValue().payload();
        assertEquals("en-US", event.data().language());
    }

    @Test
    void appendsInvitationCreatedEventWithStableIdTopicAndPartitionKey() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        var result = service.createInvitation(command("nuevo@example.com", CompanyRole.CASHIER), IDENTITY);

        var message = appendedMessage();
        var event = (CompanyInvitationCreatedEvent) message.payload();
        String invitationId = result.invitationId().toString();
        assertEquals(message.eventId(), event.eventId());
        assertEquals(message.eventId().toString(), event.id());
        assertNotEquals(result.invitationId(), message.eventId(), "The event id is not the invitation's");
        assertEquals("company.invitation.created", message.eventType());
        assertEquals(1, message.eventVersion());
        assertEquals("COMPANY_INVITATION", message.aggregateType());
        assertEquals(invitationId, message.aggregateId());
        assertEquals("company.invitation.delivery.v1", message.topic());
        assertEquals(invitationId, message.partitionKey());
        assertEquals(NOW, event.occurredAt());
        var data = event.data();
        assertEquals(result.invitationId(), data.invitationId());
        assertEquals(COMPANY_ID, data.companyId());
        assertEquals("Comercial del Caribe", data.companyName());
        assertEquals("nuevo@example.com", data.recipientEmail());
        assertEquals("CASHIER", data.role());
        assertEquals(ACTOR, data.invitedBy());
        assertEquals(result.expiresAt(), data.expiresAt());
        assertEquals("test-key-v1", event.protectedToken().keyId());
        assertEquals("AES-256-GCM", event.protectedToken().algorithm());
    }

    @Test
    void appendsTheEventAfterPersistingTheInvitation() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY);

        var inOrder = inOrder(tokens, invitations, encryption, outbox);
        inOrder.verify(tokens).generate();
        inOrder.verify(invitations).saveAndFlush(any());
        inOrder.verify(encryption).encrypt(any(), any());
        inOrder.verify(outbox).append(any());
        verify(outbox, times(1)).append(any());
    }

    @Test
    void encryptionFailureAbortsWithInternalErrorAndNoEvent() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        doThrow(new ServiceException(ErrorCode.INTERNAL, "The invitation token could not be protected"))
            .when(encryption).encrypt(any(), any());

        assertRejected(ErrorCode.INTERNAL, command("x@example.com", CompanyRole.VIEWER));
        verifyNoInteractions(outbox);
    }

    @Test
    void outboxFailurePropagatesSoTheTransactionRollsBack() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        doThrow(new DataAccessResourceFailureException("outbox down")).when(outbox).append(any());

        assertThrows(DataAccessResourceFailureException.class,
            () -> service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY));
    }

    @Test
    void outboxConstraintViolationIsNotDisguisedAsInvitationConflict() {
        givenMembership(COMPANY_ID, CompanyRole.OWNER, MembershipStatus.ACTIVE);
        var violation = integrityViolation("uk_outbox_invitation_delivery");
        doThrow(violation).when(outbox).append(any());

        assertSame(violation, assertThrows(DataIntegrityViolationException.class,
            () -> service.createInvitation(command("x@example.com", CompanyRole.VIEWER), IDENTITY)));
    }

    // --- Utilities ---

    private OutboxMessage appendedMessage() {
        var captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).append(captor.capture());
        return captor.getValue();
    }

    /** What the authorized consumer would do: rebuild the context from the event and decrypt. */
    private String decryptAppendedToken() {
        var event = (CompanyInvitationCreatedEvent) appendedMessage().payload();
        return InvitationTokenCipher.decrypt(keys.activeKey().key(), event.protectedToken(), InvitationEncryptionContext.of(event));
    }

    private String recoveredTokenHash() {
        return tokens.hash(decryptAppendedToken());
    }

    private static CreateCompanyInvitationCommand command(String email, CompanyRole role) {
        return new CreateCompanyInvitationCommand(COMPANY_ID, email, role);
    }

    private void givenMembership(long companyId, CompanyRole role, MembershipStatus status) {
        var membership = mock(CompanyMembership.class);
        when(membership.getCompany()).thenReturn(mock(Company.class));
        when(membership.getId()).thenReturn(UUID.randomUUID());
        when(membership.getRole()).thenReturn(role);
        when(membership.getStatus()).thenReturn(status);
        when(memberships.findActiveByCompanyIdAndUserId(companyId, ACTOR)).thenReturn(Optional.of(membership));
    }

    private CompanyInvitation pending(String email, Instant createdAt, Instant expiresAt) {
        var invitation = new CompanyInvitation(company, email, CompanyRole.VIEWER, tokens.generate().tokenHash(),
            UUID.randomUUID(), createdAt, expiresAt);
        ReflectionTestUtils.setField(invitation, "id", UUID.randomUUID());
        clearInvocations(tokens);
        return invitation;
    }

    private void givenPending(String email, CompanyInvitation invitation) {
        when(invitations.findByCompanyIdAndEmailAndStatus(COMPANY_ID, email, InvitationStatus.PENDING))
            .thenReturn(Optional.of(invitation));
    }

    private CompanyInvitation savedInvitation() {
        var captor = ArgumentCaptor.forClass(CompanyInvitation.class);
        verify(invitations).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private ServiceException assertRejected(ErrorCode code, CreateCompanyInvitationCommand command) {
        var exception = assertThrows(ServiceException.class, () -> service.createInvitation(command, IDENTITY));
        assertEquals(code, exception.getCode());
        return exception;
    }

    /** No invitation queries, no token, no encryption and no writes (neither invitation nor outbox). */
    private void assertNothingQueriedOrGenerated() {
        verifyNoInteractions(invitations, outbox, encryption);
        verify(tokens, never()).generate();
        verify(companies, never()).findById(any());
    }

    private static DataIntegrityViolationException integrityViolation(String constraint) {
        var cause = new ConstraintViolationException("duplicate key", new SQLException("duplicate key", "23505"), constraint);
        return new DataIntegrityViolationException("could not execute statement", cause);
    }
}
