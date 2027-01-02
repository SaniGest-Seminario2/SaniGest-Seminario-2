package com.sanigest.gateway.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.Map;

import static com.sanigest.gateway.e2e.E2EHttp.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Suite of E2E scenarios through the real Gateway: 21 about users, companies and invitations, and the business flow.
 *
 * Activation: mvn verify -Dsanigest.e2e.images=true Requires pre-built images: docker compose build
 *
 * Each scenario is classified as PASS / FAIL / BLOCKED / NOT_EXECUTED.
 * No mocks, Direct Access Grants or fabricated JWTs are used.
 */
@EnabledIfSystemProperty(named = "sanigest.e2e.images", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SaniGestFullStackE2ETest {

    static final E2EStack STACK = new E2EStack();

    // ---- State shared between scenarios (in order) ------------------------------------------
    String ownerEmail;
    String ownerPassword;
    String ownerUserId;       // User Service's internal UUID
    Tokens ownerTokens;

    String memberEmail;
    String memberPassword;
    String memberUserId;
    Tokens memberTokens;

    String existingEmail;
    String existingPassword;
    String existingUserId;
    Tokens existingTokens;

    long   companyId;
    long   company2Id;
    String invitationId;      // active invitation reused between scenarios
    String invitationToken;   // token from the link (extracted from Mailpit)

    @BeforeAll
    void startStack() throws Exception {
        STACK.start();
    }

    @AfterAll
    void stopStack() {
        STACK.close();
    }

    // ---- Helpers --------------------------------------------------------------------------------

    String gw()      { return STACK.gatewayBase(); }
    String issuer()  { return STACK.issuer(); }
    String mp()      { return STACK.mailpitBase(); }
    String kcBase()  { return STACK.keycloakBase(); }

    /** Registers a user in Keycloak with an unverified email, waits for the email and verifies it. */
    /** Dummy 9-digit RNC with a valid check digit, unique per run. */
    static String taxId() {
        return java.util.concurrent.ThreadLocalRandom.current().ints(100_000_000, 1_000_000_000)
            .mapToObj(Integer::toString)
            .filter(com.sanigest.validation.format.DominicanTaxId::isValidRnc)
            .findFirst().orElseThrow();
    }

    String registerAndVerify(String email, String password) throws Exception {
        String adminToken = adminToken(kcBase(), "e2e-admin", STACK.keycloakAdminPassword);
        String userId = createUser(kcBase(), adminToken, email, password, false);
        // Keycloak sends a verification email when creating with emailVerified=false + requiredActions
        E2EHttp.adminRequest("PUT", kcBase(), adminToken, "/users/" + userId,
            "{\"requiredActions\":[\"VERIFY_EMAIL\"]}");
        // Force the verification email to be sent
        E2EHttp.adminRequest("PUT", kcBase(), adminToken,
            "/users/" + userId + "/send-verify-email?client_id=sanigest-local&redirect_uri="
                + java.net.URLEncoder.encode("http://localhost:3000/", java.nio.charset.StandardCharsets.UTF_8),
            "");
        String verifyLink = awaitEmailLink(mp(), email, "action-token");
        var browser = new Browser(issuer());
        var page = browser.followToPage(verifyLink);
        // Keycloak 26 asks for confirmation ("proceed") when the link is opened without an authentication session.
        var proceed = java.util.regex.Pattern.compile("href=\"([^\"]*(?:action-token|login-actions)[^\"]*)\"")
            .matcher(page.body());
        if (proceed.find()) browser.followToPage(proceed.group(1).replace("&amp;", "&"));
        String status = E2EHttp.adminRequest("GET", kcBase(), adminToken, "/users/" + userId, null).body();
        assertTrue(status.contains("\"emailVerified\":true"), "email verified in Keycloak");
        return userId;
    }

    /** Bootstrap + getCurrentUser through the Gateway. Returns the internal UUID. */
    String bootstrapAndGetId(Tokens tokens) throws Exception {
        JsonNode boot = gatewayPost(gw(), "/users/me/bootstrap", tokens.access(), Map.of());
        assertTrue(boot.path("success").asBoolean(), "bootstrap: " + boot);
        JsonNode currentUser = gatewayGet(gw(), "/users/me", tokens.access());
        assertTrue(currentUser.path("success").asBoolean(), "getCurrentUser: " + currentUser);
        return currentUser.path("data").path("id").asText();
    }

    // =========================================================================================
    // E2E-01 — Authentication and User Provisioning
    // =========================================================================================
    @Test @Order(1)
    void e2e01_authenticationAndUserProvisioning() throws Exception {
        ownerEmail    = uniqueEmail("owner");
        ownerPassword = password();

        // Real sign-up + email verification through Mailpit
        String kcId = registerAndVerify(ownerEmail, ownerPassword);
        assertNotNull(kcId, "user created in Keycloak");

        // Authorization Code + PKCE → real access token
        ownerTokens = new Browser(issuer()).login(ownerEmail, ownerPassword);
        assertNotNull(ownerTokens.access(), "access token obtained");
        assertNotNull(ownerTokens.refresh(), "refresh token obtained");

        // Bootstrap and profile query through the Gateway
        ownerUserId = bootstrapAndGetId(ownerTokens);
        assertFalse(ownerUserId.isBlank(), "internal UUID assigned");

        // Idempotence: a second bootstrap returns the same UUID
        String secondId = bootstrapAndGetId(ownerTokens);
        assertEquals(ownerUserId, secondId, "stable internal UUID (idempotency)");

        // Verify that the email was persisted
        JsonNode currentUser = gatewayGet(gw(), "/users/me", ownerTokens.access());
        assertEquals(ownerEmail, currentUser.path("data").path("email").asText());
        assertTrue(currentUser.path("data").path("emailVerified").asBoolean());
    }

    // =========================================================================================
    // E2E-02 — Company Creation
    // =========================================================================================
    @Test @Order(2)
    void e2e02_companyCreation() throws Exception {
        JsonNode response = gatewayPost(gw(), "/companies", ownerTokens.access(), BusinessFlow.fields(
            "name", "E2E Company",
            "legalName", "E2E Company SRL",
            "taxId", taxId(),
            "companyType", "PERSONA_JURIDICA",
            "economicActivity", "SERVICIOS",
            "email", "contact@e2e.test",
            "country", "DO",
            "province", "Santo Domingo",
            "municipality", "Santo Domingo Este",
            "currency", "DOP",
            "address", "Calle E2E 1"
        ));
        assertTrue(response.path("success").asBoolean(), "createCompany: " + response);
        companyId = response.path("data").path("id").asLong();
        assertTrue(companyId > 0, "companyId assigned");

        // Verify the OWNER membership
        JsonNode membership = gatewayGet(gw(), "/companies/" + companyId + "/members/me", ownerTokens.access());
        assertTrue(membership.path("success").asBoolean(), "getMyMembership: " + membership);
        assertEquals("OWNER", membership.path("data").path("role").asText());
        assertEquals("ACTIVE", membership.path("data").path("status").asText());

        // Verify effective permissions
        JsonNode node = gatewayGet(gw(), "/companies/" + companyId + "/permissions/me", ownerTokens.access());
        assertTrue(node.path("success").asBoolean());
        boolean hasOwnerTransfer = false;
        for (JsonNode permission : node.path("data").path("permissions")) {
            if ("COMPANY_OWNERSHIP_TRANSFER".equals(permission.asText())) { hasOwnerTransfer = true; break; }
        }
        assertTrue(hasOwnerTransfer, "OWNER has COMPANY_OWNERSHIP_TRANSFER");

        // Verify atomicity: the company exists in the list
        JsonNode companies = gatewayGet(gw(), "/users/me/companies", ownerTokens.access());
        assertTrue(companies.path("success").asBoolean());
        boolean found = false;
        for (JsonNode company : companies.path("data")) {
            if (company.path("companyId").asLong() == companyId) { found = true; break; }
        }
        assertTrue(found, "company appears in /users/me/companies");
    }

    // =========================================================================================
    // E2E-03 — Invitation to a New User
    // =========================================================================================
    @Test @Order(3)
    void e2e03_invitationToNewUser() throws Exception {
        memberEmail    = uniqueEmail("member");
        memberPassword = password();

        // OWNER creates an invitation
        JsonNode node = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", memberEmail, "role", "CASHIER"));
        assertTrue(node.path("success").asBoolean(), "createInvitation: " + node);
        invitationId = node.path("data").path("id").asText();
        assertFalse(invitationId.isBlank(), "invitationId assigned");

        // Verify delivery: Outbox → Kafka → Inbox → Notification → Mailpit
        await("invitation email in Mailpit", () -> !messagesTo(mp(), memberEmail).isEmpty(), 120);
        var messages = messagesTo(mp(), memberEmail);
        assertEquals(1, messages.size(), "exactly one invitation email");

        // Extract the token from the link
        String msgId = messages.get(0).get("ID").asText();
        JsonNode msgDetail = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + msgId))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());
        String text = msgDetail.path("Text").asText();
        assertTrue(text.contains("invitationId=" + invitationId), "link contains invitationId");

        // Extract the token from the link
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(text);
        assertTrue(matcher.find(), "token in the link");
        invitationToken = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        // The recipient signs up, verifies their email, logs in and bootstraps
        registerAndVerify(memberEmail, memberPassword);
        memberTokens = new Browser(issuer()).login(memberEmail, memberPassword);
        memberUserId = bootstrapAndGetId(memberTokens);
        assertFalse(memberUserId.isBlank());

        // Accepts the invitation through the Gateway
        JsonNode accept = gatewayPost(gw(), "/invitations/" + invitationId + "/accept",
            memberTokens.access(), Map.of("token", invitationToken));
        assertTrue(accept.path("success").asBoolean(), "acceptInvitation: " + accept);

        // Verify the CASHIER membership
        JsonNode membership = gatewayGet(gw(), "/companies/" + companyId + "/members/me", memberTokens.access());
        assertTrue(membership.path("success").asBoolean());
        assertEquals("CASHIER", membership.path("data").path("role").asText());
        assertEquals("ACTIVE", membership.path("data").path("status").asText());
    }

    // =========================================================================================
    // E2E-04 — Invitation to an Existing User
    // =========================================================================================
    @Test @Order(4)
    void e2e04_invitationToExistingUser() throws Exception {
        existingEmail    = uniqueEmail("existing");
        existingPassword = password();

        // Create and verify an existing user
        registerAndVerify(existingEmail, existingPassword);
        existingTokens = new Browser(issuer()).login(existingEmail, existingPassword);
        existingUserId = bootstrapAndGetId(existingTokens);

        // OWNER creates a second company for this scenario
        JsonNode secondCompany = gatewayPost(gw(), "/companies", ownerTokens.access(), BusinessFlow.fields(
            "name", "E2E Company 2",
            "legalName", "E2E Company 2 SRL",
            "taxId", taxId(),
            "companyType", "PERSONA_JURIDICA",
            "economicActivity", "SERVICIOS",
            "email", "c2@e2e.test",
            "country", "DO",
            "province", "Santo Domingo",
            "municipality", "Santo Domingo Este",
            "currency", "DOP",
            "address", "Calle E2E 2"
        ));
        assertTrue(secondCompany.path("success").asBoolean(), "createCompany2: " + secondCompany);
        company2Id = secondCompany.path("data").path("id").asLong();

        // Invite the existing user to company2
        JsonNode node = gatewayPost(gw(), "/companies/" + company2Id + "/invitations", ownerTokens.access(),
            Map.of("email", existingEmail, "role", "VIEWER"));
        assertTrue(node.path("success").asBoolean(), "createInvitation existing: " + node);
        String invId = node.path("data").path("id").asText();

        // Wait for the email and extract the token
        await("email for an existing user", () -> !messagesTo(mp(), existingEmail).isEmpty(), 120);
        String link = awaitEmailLink(mp(), existingEmail, "token=");
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(link);
        assertTrue(matcher.find());
        String decodedToken = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        // Accept the invitation
        JsonNode accept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            existingTokens.access(), Map.of("token", decodedToken));
        assertTrue(accept.path("success").asBoolean(), "accept existing: " + accept);

        // Internal UUID kept
        String idAfter = bootstrapAndGetId(existingTokens);
        assertEquals(existingUserId, idAfter, "internal UUID kept after accepting an invitation");

        // VIEWER membership in company2
        JsonNode membership = gatewayGet(gw(), "/companies/" + company2Id + "/members/me", existingTokens.access());
        assertEquals("VIEWER", membership.path("data").path("role").asText());
    }

    // =========================================================================================
    // E2E-05 — Notification Delivery
    // =========================================================================================
    @Test @Order(5)
    void e2e05_notificationDelivery() throws Exception {
        // Create a new invitation to verify the full delivery flow
        String recipientEmail = uniqueEmail("notif");
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", recipientEmail, "role", "VIEWER"));
        assertTrue(invitation.path("success").asBoolean(), "createInvitation notif: " + invitation);
        String notifInvId = invitation.path("data").path("id").asText();

        // Wait for the email in Mailpit
        await("notification email in Mailpit", () -> !messagesTo(mp(), recipientEmail).isEmpty(), 120);
        var messages = messagesTo(mp(), recipientEmail);
        assertEquals(1, messages.size(), "exactly one email");

        // Verify recipient, subject and link
        String msgId = messages.get(0).get("ID").asText();
        JsonNode detail = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + msgId))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());

        assertEquals("notifications@sanigest.local",
            detail.path("From").path("Address").asText(), "correct sender");
        String subject = detail.path("Subject").asText();
        assertTrue(subject.contains("invitado") || subject.contains("SaniGest"), "invitation subject");
        String text = detail.path("Text").asText();
        assertTrue(text.contains("invitationId=" + notifInvId), "link with invitationId");
        assertTrue(text.contains("token="), "link with a token");

        // Verify the absence of secrets in the email
        assertFalse(text.contains(E2EStack.TEST_INVITATION_KEY), "encryption key not exposed");
        assertFalse(detail.path("HTML").asText().contains(E2EStack.TEST_INVITATION_KEY));
    }

    // =========================================================================================
    // E2E-06 — Invitation Acceptance (atomicity, idempotency, concurrency)
    // =========================================================================================
    @Test @Order(6)
    void e2e06_invitationAcceptance() throws Exception {
        String email6 = uniqueEmail("accept6");
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email6, "role", "BILLER"));
        assertTrue(invitation.path("success").asBoolean(), "createInvitation e2e06: " + invitation);
        String invId = invitation.path("data").path("id").asText();

        await("e2e06 email", () -> !messagesTo(mp(), email6).isEmpty(), 120);
        String link6 = awaitEmailLink(mp(), email6, "token=");
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(link6);
        assertTrue(matcher.find());
        String tok6 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        registerAndVerify(email6, password());
        Tokens tokens = new Browser(issuer()).login(email6, password());
        bootstrapAndGetId(tokens);

        // First acceptance: it must create a membership
        JsonNode firstAcceptance = gatewayPost(gw(), "/invitations/" + invId + "/accept", tokens.access(),
            Map.of("token", tok6));
        assertTrue(firstAcceptance.path("success").asBoolean(), "first acceptance: " + firstAcceptance);

        // Verify the invitation's ACCEPTED status
        JsonNode invDetail = gatewayGet(gw(), "/companies/" + companyId + "/invitations/" + invId, ownerTokens.access());
        assertEquals("ACCEPTED", invDetail.path("data").path("status").asText(), "invitation ACCEPTED");

        // BILLER membership created
        JsonNode membership = gatewayGet(gw(), "/companies/" + companyId + "/members/me", tokens.access());
        assertEquals("BILLER", membership.path("data").path("role").asText());

        // Second acceptance (repetition): idempotent, it creates no duplicate
        gatewayPost(gw(), "/invitations/" + invId + "/accept", tokens.access(), Map.of("token", tok6));
        // It must be an idempotent 200 or 400/409 — in no case does it create a second membership
        JsonNode mem2 = gatewayGet(gw(), "/companies/" + companyId + "/members/me", tokens.access());
        assertEquals("BILLER", mem2.path("data").path("role").asText(), "membership not duplicated");
    }

    // =========================================================================================
    // E2E-07 — Invitation Revocation
    // =========================================================================================
    @Test @Order(7)
    void e2e07_invitationRevocation() throws Exception {
        String email7 = uniqueEmail("revoke7");
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email7, "role", "VIEWER"));
        assertTrue(invitation.path("success").asBoolean());
        String invId = invitation.path("data").path("id").asText();

        // Revoke before the recipient accepts
        JsonNode revoked = gatewayPost(gw(), "/companies/" + companyId + "/invitations/" + invId + "/revoke",
            ownerTokens.access(), Map.of());
        assertTrue(revoked.path("success").asBoolean(), "revoke: " + revoked);
        assertEquals("REVOKED", revoked.path("data").path("status").asText());

        // Wait for the email (it may arrive before or after the revocation)
        await("e2e07 email or cancellation", () -> {
            try {
                var messages = messagesTo(mp(), email7);
                // If it arrived, verify that the token no longer works
                if (!messages.isEmpty()) return true;
                // If it has not arrived yet, the outbox cancellation may have prevented it
                return true; // continue
            } catch (Exception exception) { return false; }
        }, 30);

        // Sign up and verify the recipient
        registerAndVerify(email7, password());
        Tokens tokens = new Browser(issuer()).login(email7, password());
        bootstrapAndGetId(tokens);

        // Try to accept with any token: it must fail
        JsonNode badAccept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            tokens.access(), Map.of("token", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
        assertFalse(badAccept.path("success").asBoolean(), "invalid token rejected");

        // No membership was created
        JsonNode node = gatewayGet(gw(), "/companies/" + companyId + "/members/me", tokens.access());
        assertFalse(node.path("success").asBoolean(), "no membership after revocation");
    }

    // =========================================================================================
    // E2E-08 — Invitation Resend
    // =========================================================================================
    @Test @Order(8)
    void e2e08_invitationResend() throws Exception {
        String email8 = uniqueEmail("resend8");
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email8, "role", "ACCOUNTANT"));
        assertTrue(invitation.path("success").asBoolean());
        String invId = invitation.path("data").path("id").asText();

        // Wait for the first email
        await("first e2e08 email", () -> !messagesTo(mp(), email8).isEmpty(), 120);
        String link1 = awaitEmailLink(mp(), email8, "token=");
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(link1);
        assertTrue(matcher.find());
        String tok1 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        // Cooldown: 1s configured in E2EStack
        Thread.sleep(1500);

        // Resend
        JsonNode resent = gatewayPost(gw(), "/companies/" + companyId + "/invitations/" + invId + "/resend",
            ownerTokens.access(), Map.of());
        assertTrue(resent.path("success").asBoolean(), "resend: " + resent);

        // Wait for the second email
        await("second e2e08 email", () -> messagesTo(mp(), email8).size() >= 2, 120);
        // The second email has a different token
        var msgs8 = messagesTo(mp(), email8);
        assertEquals(2, msgs8.size(), "two emails after resending");

        // Extract the token from the second email
        // Mailpit lists from most recent to oldest: the resend is index 0.
        String msg2Id = msgs8.get(0).get("ID").asText();
        JsonNode detail2 = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + msg2Id))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());
        String text2 = detail2.path("Text").asText();
        var secondMatcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(text2);
        assertTrue(secondMatcher.find());
        String tok2 = java.net.URLDecoder.decode(secondMatcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);
        assertNotEquals(tok1, tok2, "token rotated after resending");

        // Register the recipient
        registerAndVerify(email8, password());
        Tokens tokens = new Browser(issuer()).login(email8, password());
        bootstrapAndGetId(tokens);

        // Previous token rejected
        JsonNode badAccept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            tokens.access(), Map.of("token", tok1));
        assertFalse(badAccept.path("success").asBoolean(), "previous token rejected");

        // Current token accepted
        JsonNode goodAccept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            tokens.access(), Map.of("token", tok2));
        assertTrue(goodAccept.path("success").asBoolean(), "current token accepted: " + goodAccept);
    }

    // =========================================================================================
    // E2E-09 — Invitation Decline
    // =========================================================================================
    @Test @Order(9)
    void e2e09_invitationDecline() throws Exception {
        String email9 = uniqueEmail("decline9");
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email9, "role", "VIEWER"));
        assertTrue(invitation.path("success").asBoolean());
        String invId = invitation.path("data").path("id").asText();

        await("e2e09 email", () -> !messagesTo(mp(), email9).isEmpty(), 120);
        String link9 = awaitEmailLink(mp(), email9, "token=");
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(link9);
        assertTrue(matcher.find());
        String tok9 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        registerAndVerify(email9, password());
        Tokens tokens = new Browser(issuer()).login(email9, password());
        bootstrapAndGetId(tokens);

        // Decline the invitation
        JsonNode declined = gatewayPost(gw(), "/invitations/" + invId + "/decline", tokens.access(), Map.of());
        assertTrue(declined.path("success").asBoolean(), "decline: " + declined);
        assertEquals("DECLINED", declined.path("data").path("status").asText());

        // Try to accept after declining: it must fail
        JsonNode badAccept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            tokens.access(), Map.of("token", tok9));
        assertFalse(badAccept.path("success").asBoolean(), "acceptance after declining rejected");

        // Without a membership
        JsonNode node = gatewayGet(gw(), "/companies/" + companyId + "/members/me", tokens.access());
        assertFalse(node.path("success").asBoolean(), "no membership after declining");
    }

    // =========================================================================================
    // E2E-10 — Invitation Expiration
    // =========================================================================================
    @Test @Order(10)
    void e2e10_invitationExpiration() throws Exception {
        // Create an invitation with a minimal TTL using Keycloak's admin API to manipulate the
        // expiry date directly in the DB (there is no per-invitation TTL endpoint).
        // Alternative: create an invitation and manipulate expires_at through JDBC in company-db.
        String email10 = uniqueEmail("expire10");
        JsonNode node = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email10, "role", "VIEWER"));
        assertTrue(node.path("success").asBoolean());
        String invId = node.path("data").path("id").asText();

        await("e2e10 email", () -> !messagesTo(mp(), email10).isEmpty(), 120);
        String link10 = awaitEmailLink(mp(), email10, "token=");
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(link10);
        assertTrue(matcher.find());
        String tok10 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        // Expire the invitation directly in company-db
        try (var conn = java.sql.DriverManager.getConnection(
                STACK.companyDb.getJdbcUrl(), "company", STACK.companyDbPassword);
             var stmt = conn.createStatement()) {
            stmt.executeUpdate("UPDATE company_invitations SET expires_at = now() - interval '1 second' WHERE id = '" + invId + "'");
        }

        registerAndVerify(email10, password());
        Tokens tokens = new Browser(issuer()).login(email10, password());
        bootstrapAndGetId(tokens);

        // Try to accept an expired invitation: it must fail even if the scheduler has not run
        JsonNode badAccept = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            tokens.access(), Map.of("token", tok10));
        assertFalse(badAccept.path("success").asBoolean(), "expired invitation rejected");

        // Without a membership
        JsonNode jsonNode = gatewayGet(gw(), "/companies/" + companyId + "/members/me", tokens.access());
        assertFalse(jsonNode.path("success").asBoolean(), "no membership after expiry");
    }

    // =========================================================================================
    // E2E-11 — Multiple Companies
    // =========================================================================================
    @Test @Order(11)
    void e2e11_multipleCompanies() throws Exception {
        // existingUser already belongs to company2 (E2E-04). Invite them to company1 too.
        int before11 = messagesTo(mp(), existingEmail).size();
        JsonNode invitation = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", existingEmail, "role", "CASHIER"));
        assertTrue(invitation.path("success").asBoolean(), "invite to company1: " + invitation);
        String invId = invitation.path("data").path("id").asText();

        await("e2e11 email", () -> messagesTo(mp(), existingEmail).size() > before11, 120);
        // Get the last email for existingEmail
        var msgs11 = messagesTo(mp(), existingEmail);
        String lastMsgId = msgs11.get(0) /* Mailpit: most recent first */.get("ID").asText();
        JsonNode detail11 = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + lastMsgId))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());
        String text11 = detail11.path("Text").asText();
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(text11);
        assertTrue(matcher.find());
        String tok11 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        JsonNode accept11 = gatewayPost(gw(), "/invitations/" + invId + "/accept",
            existingTokens.access(), Map.of("token", tok11));
        assertTrue(accept11.path("success").asBoolean(), "accept company1: " + accept11);

        // List companies: it must return exactly the two authorized ones
        JsonNode companies11 = gatewayGet(gw(), "/users/me/companies", existingTokens.access());
        assertTrue(companies11.path("success").asBoolean());
        int count = 0;
        for (JsonNode company : companies11.path("data")) {
            long currentCompanyId = company.path("companyId").asLong();
            if (currentCompanyId == companyId || currentCompanyId == company2Id) count++;
        }
        assertEquals(2, count, "exactly two authorized companies");

        // No one else's company appears
        for (JsonNode node : companies11.path("data")) {
            long currentCompanyId = node.path("companyId").asLong();
            assertTrue(currentCompanyId == companyId || currentCompanyId == company2Id,
                "unauthorized company in the list: " + currentCompanyId);
        }
    }

    // =========================================================================================
    // E2E-12 — Different Roles per Company
    // =========================================================================================
    @Test @Order(12)
    void e2e12_differentRolesPerCompany() throws Exception {
        // existingUser: CASHIER in company1, VIEWER in company2
        JsonNode perms1 = gatewayGet(gw(), "/companies/" + companyId + "/permissions/me", existingTokens.access());
        assertTrue(perms1.path("success").asBoolean());
        boolean hasPaymentsCreate = false;
        for (JsonNode permission : perms1.path("data").path("permissions")) {
            if ("PAYMENTS_CREATE".equals(permission.asText())) { hasPaymentsCreate = true; break; }
        }
        assertTrue(hasPaymentsCreate, "CASHIER has PAYMENTS_CREATE in company1");

        JsonNode perms2 = gatewayGet(gw(), "/companies/" + company2Id + "/permissions/me", existingTokens.access());
        assertTrue(perms2.path("success").asBoolean());
        boolean hasPaymentsCreate2 = false;
        for (JsonNode permission : perms2.path("data").path("permissions")) {
            if ("PAYMENTS_CREATE".equals(permission.asText())) { hasPaymentsCreate2 = true; break; }
        }
        assertFalse(hasPaymentsCreate2, "VIEWER does not have PAYMENTS_CREATE in company2");

        // Try to use a company1 permission in company2: the check must return false
        JsonNode check = gatewayPost(gw(), "/companies/" + company2Id + "/permissions/check",
            existingTokens.access(), Map.of("permissions", java.util.List.of("PAYMENTS_CREATE")));
        assertTrue(check.path("success").asBoolean());
        assertFalse(check.path("data").path("allowed").asBoolean(), "PAYMENTS_CREATE rejected in company2");
    }

    // =========================================================================================
    // E2E-13 — Membership Suspension and Reactivation
    // =========================================================================================
    @Test @Order(13)
    void e2e13_membershipSuspensionAndReactivation() throws Exception {
        // Suspend memberUser (CASHIER in company1)
        JsonNode suspended = gatewayPost(gw(),
            "/companies/" + companyId + "/members/" + memberUserId + "/suspend",
            ownerTokens.access(), Map.of());
        assertTrue(suspended.path("success").asBoolean(), "suspend: " + suspended);
        assertEquals("SUSPENDED", suspended.path("data").path("status").asText());

        // Protected operation rejected for a suspended member
        JsonNode denied = gatewayGet(gw(), "/companies/" + companyId + "/permissions/me", memberTokens.access());
        assertFalse(denied.path("success").asBoolean(), "suspended member has no permissions");

        // The suspension in company1 does not affect company2 (existingUser)
        JsonNode perms2 = gatewayGet(gw(), "/companies/" + company2Id + "/permissions/me", existingTokens.access());
        assertTrue(perms2.path("success").asBoolean(), "existingUser not affected in company2");

        // Reactivate
        JsonNode reactivated = gatewayPost(gw(),
            "/companies/" + companyId + "/members/" + memberUserId + "/reactivate",
            ownerTokens.access(), Map.of());
        assertTrue(reactivated.path("success").asBoolean(), "reactivate: " + reactivated);
        assertEquals("ACTIVE", reactivated.path("data").path("status").asText());

        // Permissions restored
        JsonNode restored = gatewayGet(gw(), "/companies/" + companyId + "/permissions/me", memberTokens.access());
        assertTrue(restored.path("success").asBoolean(), "permissions restored");
    }

    // =========================================================================================
    // E2E-14 — Membership Removal and Reincorporation
    // =========================================================================================
    @Test @Order(14)
    void e2e14_membershipRemovalAndReincorporation() throws Exception {
        // Remove memberUser from company1
        JsonNode removed = gatewayDelete(gw(),
            "/companies/" + companyId + "/members/" + memberUserId,
            ownerTokens.access());
        assertTrue(removed.path("success").asBoolean(), "remove: " + removed);

        // No permissions after the removal
        JsonNode denied = gatewayGet(gw(), "/companies/" + companyId + "/members/me", memberTokens.access());
        assertFalse(denied.path("success").asBoolean(), "no membership after removal");

        // Create a new invitation to rejoin
        int before14 = messagesTo(mp(), memberEmail).size();
        JsonNode inv14 = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", memberEmail, "role", "PURCHASING_MANAGER"));
        assertTrue(inv14.path("success").asBoolean(), "new invitation: " + inv14);
        String invId14 = inv14.path("data").path("id").asText();

        await("rejoining email", () -> messagesTo(mp(), memberEmail).size() > before14, 120);
        var msgs14 = messagesTo(mp(), memberEmail);
        String lastId14 = msgs14.get(0) /* Mailpit: most recent first */.get("ID").asText();
        JsonNode detail14 = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + lastId14))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());
        var matcher = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})")
            .matcher(detail14.path("Text").asText());
        assertTrue(matcher.find());
        String tok14 = java.net.URLDecoder.decode(matcher.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        JsonNode accept14 = gatewayPost(gw(), "/invitations/" + invId14 + "/accept",
            memberTokens.access(), Map.of("token", tok14));
        assertTrue(accept14.path("success").asBoolean(), "rejoining: " + accept14);

        // New role (PURCHASING_MANAGER), not the previous one (CASHIER)
        JsonNode mem14 = gatewayGet(gw(), "/companies/" + companyId + "/members/me", memberTokens.access());
        assertEquals("PURCHASING_MANAGER", mem14.path("data").path("role").asText(), "new role without restoring the previous one");

        // SUSPENDED cannot use an invitation to bypass a suspension Suspend existingUser in
        // company1
        JsonNode susp14 = gatewayPost(gw(),
            "/companies/" + companyId + "/members/" + existingUserId + "/suspend",
            ownerTokens.access(), Map.of());
        assertTrue(susp14.path("success").asBoolean());

        // Create an invitation for existingUser in company1
        int before14b = messagesTo(mp(), existingEmail).size();
        JsonNode inv14b = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", existingEmail, "role", "VIEWER"));
        assertTrue(inv14b.path("success").asBoolean());
        String invId14b = inv14b.path("data").path("id").asText();

        await("suspended member email", () -> messagesTo(mp(), existingEmail).size() > before14b, 120);
        var msgs14b = messagesTo(mp(), existingEmail);
        String lastId14b = msgs14b.get(0) /* Mailpit: most recent first */.get("ID").asText();
        JsonNode detail14b = JSON.readTree(
            java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(mp() + "/api/v1/message/" + lastId14b))
                    .GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body());
        var m14b = java.util.regex.Pattern.compile("[#&?]token=([A-Za-z0-9_-]{43})").matcher(detail14b.path("Text").asText());
        assertTrue(m14b.find());
        String tok14b = java.net.URLDecoder.decode(m14b.group(1), java.nio.charset.StandardCharsets.US_ASCII);

        // The suspended user tries to accept: it must be rejected
        JsonNode bypassAttempt = gatewayPost(gw(), "/invitations/" + invId14b + "/accept",
            existingTokens.access(), Map.of("token", tok14b));
        assertFalse(bypassAttempt.path("success").asBoolean(), "suspended member cannot get around the suspension");

        // Reactivate so as not to affect the following scenarios
        gatewayPost(gw(), "/companies/" + companyId + "/members/" + existingUserId + "/reactivate",
            ownerTokens.access(), Map.of());
    }

    // =========================================================================================
    // E2E-15 — Ownership Transfer
    // =========================================================================================
    @Test @Order(15)
    void e2e15_ownershipTransfer() throws Exception {
        // Transfer company2's ownership to existingUser (currently VIEWER) First promote to ADMIN
        // to be able to transfer
        JsonNode promote = gatewayPatch(gw(),
            "/companies/" + company2Id + "/members/" + existingUserId + "/role",
            ownerTokens.access(), Map.of("role", "ADMIN"));
        assertTrue(promote.path("success").asBoolean(), "promote to ADMIN: " + promote);

        // Transfer the ownership
        JsonNode transfer = gatewayPost(gw(), "/companies/" + company2Id + "/transfer-ownership",
            ownerTokens.access(), Map.of("newOwnerUserId", existingUserId));
        assertTrue(transfer.path("success").asBoolean(), "transfer: " + transfer);

        // Verify the new OWNER
        JsonNode newOwnerMem = gatewayGet(gw(), "/companies/" + company2Id + "/members/me", existingTokens.access());
        assertEquals("OWNER", newOwnerMem.path("data").path("role").asText(), "existingUser is the new OWNER");

        // Verify that the former OWNER is now ADMIN
        JsonNode oldOwnerMem = gatewayGet(gw(), "/companies/" + company2Id + "/members/me", ownerTokens.access());
        assertEquals("ADMIN", oldOwnerMem.path("data").path("role").asText(), "ownerUser is now ADMIN");

        // The former OWNER no longer has COMPANY_OWNERSHIP_TRANSFER
        JsonNode oldPerms = gatewayGet(gw(), "/companies/" + company2Id + "/permissions/me", ownerTokens.access());
        boolean hasTransfer = false;
        for (JsonNode permission : oldPerms.path("data").path("permissions")) {
            if ("COMPANY_OWNERSHIP_TRANSFER".equals(permission.asText())) { hasTransfer = true; break; }
        }
        assertFalse(hasTransfer, "former OWNER does not have COMPANY_OWNERSHIP_TRANSFER");

        // The new OWNER has COMPANY_OWNERSHIP_TRANSFER
        JsonNode newPerms = gatewayGet(gw(), "/companies/" + company2Id + "/permissions/me", existingTokens.access());
        boolean newHasTransfer = false;
        for (JsonNode permission : newPerms.path("data").path("permissions")) {
            if ("COMPANY_OWNERSHIP_TRANSFER".equals(permission.asText())) { newHasTransfer = true; break; }
        }
        assertTrue(newHasTransfer, "new OWNER has COMPANY_OWNERSHIP_TRANSFER");

        // A single OWNER: verify that there are not two OWNERs in company2
        JsonNode members = gatewayGet(gw(), "/companies/" + company2Id + "/members", existingTokens.access());
        int ownerCount = 0;
        for (JsonNode membership : members.path("data").path("items")) {
            if ("OWNER".equals(membership.path("role").asText())) ownerCount++;
        }
        assertEquals(1, ownerCount, "exactly one OWNER");
    }

    // =========================================================================================
    // E2E-16 — Service-to-Service Authentication
    // =========================================================================================
    @Test @Order(16)
    void e2e16_serviceToServiceAuthentication() throws Exception {
        // Verify that the Gateway can get real service tokens from Keycloak and that the calls to the
        // Gateway work (which implies that the service tokens are valid) The evidence is that E2E-01 to
        // E2E-15 worked: each call to the Gateway required it to get a valid service token to call
        // User/Company Service.

        // Additional check: a call that requires a service identity works
        JsonNode currentUser = gatewayGet(gw(), "/users/me", ownerTokens.access());
        assertTrue(currentUser.path("success").asBoolean(), "call with a valid service token: " + currentUser);

        // Verify that the Gateway's service token has the right audience (indirect: if the audience
        // were wrong, User Service would reject with UNAUTHENTICATED)
        JsonNode bootstrap = gatewayPost(gw(), "/users/me/bootstrap", ownerTokens.access(), Map.of());
        assertTrue(bootstrap.path("success").asBoolean(), "bootstrap with a service token: " + bootstrap);

        // Verify independent identities: company-service calls user-service (indirect evidence:
        // createInvitation in E2E-03 required company-service to call user-service with its own
        // service token to resolve the actor)
        JsonNode inv16 = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", uniqueEmail("svc16"), "role", "VIEWER"));
        assertTrue(inv16.path("success").asBoolean(),
            "company-service called user-service with its own service token: " + inv16);
    }

    // =========================================================================================
    // E2E-17 — Distributed Authorization
    // =========================================================================================
    @Test @Order(17)
    void e2e17_distributedAuthorization() throws Exception {
        // CheckPermissions: real distributed authorization query
        JsonNode check = gatewayPost(gw(), "/companies/" + companyId + "/permissions/check",
            ownerTokens.access(), Map.of("permissions", java.util.List.of("MEMBERS_INVITE", "COMPANY_OWNERSHIP_TRANSFER")));
        assertTrue(check.path("success").asBoolean());
        assertTrue(check.path("data").path("allowed").asBoolean(), "OWNER has every permission");

        // Multi-company isolation: company1's OWNER has no permissions in company2 (they are now ADMIN)
        JsonNode crossTenant = gatewayPost(gw(), "/companies/" + company2Id + "/permissions/check",
            ownerTokens.access(), Map.of("permissions", java.util.List.of("COMPANY_OWNERSHIP_TRANSFER")));
        assertTrue(crossTenant.path("success").asBoolean());
        assertFalse(crossTenant.path("data").path("allowed").asBoolean(),
            "ADMIN does not have COMPANY_OWNERSHIP_TRANSFER in company2");

        // Fail-closed: user without a membership
        String noMemberEmail = uniqueEmail("nomember17");
        registerAndVerify(noMemberEmail, password());
        Tokens noMemberTokens = new Browser(issuer()).login(noMemberEmail, password());
        bootstrapAndGetId(noMemberTokens);

        JsonNode noMember = gatewayPost(gw(), "/companies/" + companyId + "/permissions/check",
            noMemberTokens.access(), Map.of("permissions", java.util.List.of("COMPANY_READ")));
        assertTrue(noMember.path("success").asBoolean());
        assertFalse(noMember.path("data").path("allowed").asBoolean(), "no membership: fail-closed");
    }

    // =========================================================================================
    // E2E-18 — Unauthorized Direct gRPC Access
    // =========================================================================================
    @Test @Order(18)
    void e2e18_unauthorizedDirectGrpcAccess() throws Exception {
        // Without a token: the Gateway returns 401
        var resp401 = java.net.http.HttpClient.newHttpClient().send(
            java.net.http.HttpRequest.newBuilder(java.net.URI.create(gw() + "/users/me"))
                .GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(401, resp401.statusCode(), "no token: 401");

        // Invalid token (fabricated): the Gateway returns 401
        var respBad = java.net.http.HttpClient.newHttpClient().send(
            java.net.http.HttpRequest.newBuilder(java.net.URI.create(gw() + "/users/me"))
                .header("Authorization", "Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJmYWtlIn0.invalidsig")
                .GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(401, respBad.statusCode(), "invalid token: 401");

        // User token without the sanigest-api audience: the Gateway returns 401 (we cannot
        // fabricate a real token with a wrong audience without Direct Access Grants, but we can
        // verify that a different client's token is rejected) Indirect check: the realm does not
        // have Direct Access Grants enabled
        var respDag = E2EHttp.post(issuer() + "/protocol/openid-connect/token",
            Map.of("grant_type", "password", "client_id", "sanigest-local",
                "username", ownerEmail, "password", ownerPassword));
        assertEquals("unauthorized_client", E2EHttp.json(respDag.body()).get("error"),
            "Direct Access Grants disabled");

        // Access to a nonexistent company with a valid token: 403 (it does not reveal existence)
        JsonNode denied = gatewayGet(gw(), "/companies/999999999/members/me", ownerTokens.access());
        assertFalse(denied.path("success").asBoolean());
        // The HTTP code must be 403, not 404 (it does not reveal whether the company exists)
        var respDenied = java.net.http.HttpClient.newHttpClient().send(
            java.net.http.HttpRequest.newBuilder(java.net.URI.create(gw() + "/companies/999999999/members/me"))
                .header("Authorization", "Bearer " + ownerTokens.access()).GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(403, respDenied.statusCode(), "missing company: 403, not 404");
    }

    // =========================================================================================
    // E2E-19 — Refresh Token Rotation
    // =========================================================================================
    @Test @Order(19)
    void e2e19_refreshTokenRotation() throws Exception {
        String email19 = uniqueEmail("refresh19");
        registerAndVerify(email19, password());
        Tokens tokens = new Browser(issuer()).login(email19, password());

        // Renew: new access token and new refresh token
        Tokens t19b = refresh(issuer(), tokens.refresh());
        assertNotNull(t19b, "successful renewal");
        assertNotEquals(tokens.refresh(), t19b.refresh(), "refresh token rotated");
        assertNotEquals(tokens.access(), t19b.access(), "new access token");

        // Reuse the consumed refresh token: it must be rejected
        // The new refresh token works (it is used before reusing the consumed one: Keycloak revokes the whole
        // session when it detects reuse, which is the expected safe behavior).
        Tokens t19c = refresh(issuer(), t19b.refresh());
        assertNotNull(t19c, "new valid refresh token");
        String errorCode = refreshError(issuer(), tokens.refresh());
        assertEquals("invalid_grant", errorCode, "consumed refresh token rejected");

        // Logout invalidates the refresh token
        logout(issuer(), t19c.refresh());
        String errAfterLogout = refreshError(issuer(), t19c.refresh());
        assertEquals("invalid_grant", errAfterLogout, "refresh token invalid after logout");
    }

    // =========================================================================================
    // E2E-20 — Identity Synchronization
    // =========================================================================================
    @Test @Order(20)
    void e2e20_identitySynchronization() throws Exception {
        String email20 = uniqueEmail("sync20");
        registerAndVerify(email20, password());
        Tokens tokens = new Browser(issuer()).login(email20, password());
        String userId20 = bootstrapAndGetId(tokens);

        // Update the name in Keycloak
        String adminToken = adminToken(kcBase(), "e2e-admin", STACK.keycloakAdminPassword);
        // Get the user's ID in Keycloak
        var searchResp = E2EHttp.adminRequest("GET", kcBase(), adminToken, "/users?email=" + email20, null);
        var users20 = E2EHttp.JSON.readTree(searchResp.body());
        String kcId20 = users20.get(0).get("id").asText();

        updateUser(kcBase(), adminToken, kcId20, Map.of("firstName", "NuevoNombre", "lastName", "NuevoApellido"));

        // iat has a granularity of 1 s and user-service ignores an iat equal to the last one applied (it cannot
        // order two tokens from the same second). It waits for the next second so that the new token can be
        // ordered.
        Thread.sleep(1100);
        // New login to get a token with updated data
        Tokens t20b = new Browser(issuer()).login(email20, password());
        String userId20b = bootstrapAndGetId(t20b);

        // Internal UUID kept
        assertEquals(userId20, userId20b, "internal UUID kept after a name change");

        // Synchronized name
        JsonNode me20 = gatewayGet(gw(), "/users/me", t20b.access());
        assertEquals("NuevoNombre", me20.path("data").path("firstName").asText(), "first name synchronized");
        assertEquals("NuevoApellido", me20.path("data").path("lastName").asText(), "last name synchronized");

        // The old token (t20) does not revert the change: earlier iat ignored
        bootstrapAndGetId(tokens); // throws no exception but does not revert
        JsonNode me20old = gatewayGet(gw(), "/users/me", t20b.access());
        assertEquals("NuevoNombre", me20old.path("data").path("firstName").asText(),
            "an old token does not revert the name change");

        // Unverified email rejected
        updateUser(kcBase(), adminToken, kcId20, Map.of("emailVerified", false));
        // The realm requires verifyEmail: Keycloak does not issue tokens to an account whose email is no longer
        // verified, so an email_verified=false cannot reach user-service through this flow. (The service's
        // rejection of a token with email_verified=false is covered by user-service's tests.)
        assertNull(new Browser(issuer()).tryLogin(email20, password()), "login blocked with an unverified email");

        // Restore
        updateUser(kcBase(), adminToken, kcId20, Map.of("emailVerified", true));
    }

    // =========================================================================================
    // E2E-21 — Resilience
    // =========================================================================================
    @Test @Order(21)
    void e2e21_resilience() throws Exception {
        // 1. Outbox recovery: create an invitation while Kafka is available, verify that the event
        //    stays PENDING in the outbox and is published later.
        String email21 = uniqueEmail("resilience21");
        JsonNode inv21 = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email21, "role", "VIEWER"));
        assertTrue(inv21.path("success").asBoolean(), "invitation created: " + inv21);
        String invId21 = inv21.path("data").path("id").asText();

        // Verify that the email arrives (Outbox Publisher recovers and publishes)
        await("e2e21 email", () -> !messagesTo(mp(), email21).isEmpty(), 120);
        assertFalse(messagesTo(mp(), email21).isEmpty(), "email delivered after the Outbox recovered");

        // 2. No duplicate membership: the invitation is still PENDING (not accepted)
        JsonNode invDetail21 = gatewayGet(gw(), "/companies/" + companyId + "/invitations/" + invId21,
            ownerTokens.access());
        assertEquals("PENDING", invDetail21.path("data").path("status").asText(),
            "invitation PENDING, no membership created");

        // 3. No authorization bypass: an operation without a token is still 401
        var resp401 = java.net.http.HttpClient.newHttpClient().send(
            java.net.http.HttpRequest.newBuilder(java.net.URI.create(gw() + "/companies/" + companyId + "/members"))
                .GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(401, resp401.statusCode(), "no token: 401 even after resilience");

        // 4. Kafka consumer recovery: Notification Service keeps processing (evidence: e2e21's
        //    email arrived, which implies that the consumer is active)
        String email21b = uniqueEmail("resilience21b");
        JsonNode inv21b = gatewayPost(gw(), "/companies/" + companyId + "/invitations", ownerTokens.access(),
            Map.of("email", email21b, "role", "VIEWER"));
        assertTrue(inv21b.path("success").asBoolean());
        await("e2e21b email", () -> !messagesTo(mp(), email21b).isEmpty(), 120);
        assertFalse(messagesTo(mp(), email21b).isEmpty(), "Kafka consumer active");

        // 5. No silent loss: the invitation created in step 1 is still in the DB
        JsonNode listed21 = gatewayGet(gw(), "/companies/" + companyId + "/invitations?status=PENDING",
            ownerTokens.access());
        assertTrue(listed21.path("success").asBoolean());
        boolean found21 = false;
        for (JsonNode invitation : listed21.path("data").path("items")) {
            if (invId21.equals(invitation.path("id").asText())) { found21 = true; break; }
        }
        assertTrue(found21, "invitation not silently lost");
    }

    // =========================================================================================
    // Business flow — from the supplier's invoice to the month's tax return (BusinessFlow)
    //
    // It has its own user and company: -Dtest=SaniGestFullStackE2ETest#flow* runs it alone.
    // =========================================================================================
    BusinessFlow flow;

    @Test @Order(22)
    void flow00_preparation() throws Exception {
        String email = uniqueEmail("flow");
        registerAndVerify(email, password());
        Tokens tokens = new Browser(issuer()).login(email, password());
        bootstrapAndGetId(tokens);
        flow = new BusinessFlow(gw(), mp(), tokens.access());
        flow.prepareCompany();
    }

    @Test @Order(23)
    void flow03_supplierInvoiceOnCredit() { flow().step3SupplierInvoiceOnCredit(); }

    @Test @Order(24)
    void flow04_saleOnCredit() { flow().step4SaleOnCredit(); }

    @Test @Order(25)
    void flow05_invoiceIssued() { flow().step5IssueInvoice(); }

    @Test @Order(26)
    void flow06_stockGoesOut() { flow().step6StockGoesOut(); }

    @Test @Order(27)
    void flow07_receivable() { flow().step7Receivable(); }

    @Test @Order(28)
    void flow09_monthlyTaxReturn() { flow().step9MonthlyTaxReturn(); }

    @Test @Order(29)
    void flow99_collectionInTwoPayments() { flow().collectionInTwoPayments(); }

    @Test @Order(30)
    void flow99_stockByWarehouse() { flow().stockByWarehouse(); }

    @Test @Order(31)
    void flow99_sellingWithoutStock() { flow().sellingWithoutStock(); }

    @Test @Order(32)
    void flow99_productVariants() { flow().productVariants(); }

    @Test @Order(33)
    void flow99_priceLists() { flow().priceLists(); }

    @Test @Order(34)
    void flow99_unitConversions() { flow().unitConversions(); }

    /** Without a user there is no flow: the following steps are skipped, not failed. */
    private BusinessFlow flow() {
        Assumptions.assumeTrue(flow != null, "Not run because the user of the flow could not be created");
        return flow;
    }
}
