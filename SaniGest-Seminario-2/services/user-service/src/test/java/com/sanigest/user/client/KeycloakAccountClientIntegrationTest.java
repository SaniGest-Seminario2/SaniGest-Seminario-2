package com.sanigest.user.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.config.properties.KeycloakAccountProperties;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Against a real Keycloak, with the repository's realm and the client its provisioning creates. */
@Testcontainers
class KeycloakAccountClientIntegrationTest {

    private static final String CURRENT = "actual-123456";
    private static final String NEXT = "nueva con espacios & ñ";
    private static final String ADMIN_PASSWORD = UUID.randomUUID().toString();
    private static final String SECRET = secret();
    private static final Path INFRA = Path.of("..", "..", "infrastructure", "keycloak").toAbsolutePath().normalize();
    private static final Network NETWORK = Network.newNetwork();

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")
        .withNetwork(NETWORK).withNetworkAliases("keycloak")
        .withCommand("start-dev", "--import-realm")
        .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "tc-admin")
        .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
        .withEnv("KC_HEALTH_ENABLED", "true")
        .withFileSystemBind(INFRA.resolve("realm-sanigest.json").toString(),
            "/opt/keycloak/data/import/sanigest-realm.json", BindMode.READ_ONLY)
        .withExposedPorts(8080, 9000)
        .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200)
            .withStartupTimeout(Duration.ofMinutes(3)));

    private static String base;
    private static KeycloakAccountClient client;

    @BeforeAll
    static void provision() {
        try (var provisioner = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")) {
            // The same functions as the real script, only for this client: the full script takes several minutes.
            provisioner.withNetwork(NETWORK)
                .withCreateContainerCmdModifier(createContainerCmd -> createContainerCmd.withEntrypoint("/bin/bash",
                    "-c",
                    "source <(sed '$d' /opt/sanigest/provision-realm.sh); wait_for_keycloak; ensure_user_service_client"))
                .withEnv("KEYCLOAK_ADMIN_USERNAME", "tc-admin")
                .withEnv("KEYCLOAK_ADMIN_PASSWORD", ADMIN_PASSWORD)
                .withEnv("USER_SERVICE_CLIENT_SECRET", SECRET)
                .withFileSystemBind(INFRA.resolve("provision-realm.sh").toString(), "/opt/sanigest/provision-realm.sh",
                    BindMode.READ_ONLY)
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(3)));
            provisioner.start();
        }
        base = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        client = new KeycloakAccountClient(new KeycloakAccountProperties(URI.create(base), "sanigest",
            "sanigest-user-service", SECRET, Duration.ofSeconds(10)));
    }

    @Test
    void changesThePasswordAndLeavesNoSessionBehind() throws Exception {
        String id = createUser();
        client.changePassword(id, CURRENT, NEXT);

        assertThat(admin("GET", "/users/" + id + "/sessions", "").body()).isEqualTo("[]");
        assertRejected(id, CURRENT, "otra-nueva-123", ErrorCode.INVALID_ARGUMENT, KeycloakAccountClient.WRONG_PASSWORD);
        client.changePassword(id, NEXT, CURRENT);
    }

    @Test
    void theRealmPolicyDecidesOnTheNewPassword() throws Exception {
        assertRejected(createUser(), CURRENT, "corta", ErrorCode.INVALID_ARGUMENT, KeycloakAccountClient.REJECTED_PASSWORD);
    }

    @Test
    void repeatedFailuresLockTheAccountEvenWithTheRightPassword() throws Exception {
        String id = createUser();
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> client.changePassword(id, "incorrecta-123", NEXT)).isInstanceOf(ServiceException.class);
        }
        assertRejected(id, CURRENT, NEXT, ErrorCode.RESOURCE_EXHAUSTED, KeycloakAccountClient.LOCKED);
    }

    private static void assertRejected(String id, String current, String next, ErrorCode code, String message) {
        assertThatThrownBy(() -> client.changePassword(id, current, next))
            .isInstanceOfSatisfying(ServiceException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo(code);
                assertThat(exception.getMessage()).isEqualTo(message);
            });
    }

    private static String createUser() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        String location = admin("POST", "/users", """
            {"username":"%s","email":"%s","firstName":"Ana","lastName":"Prueba","enabled":true,"emailVerified":true,
             "credentials":[{"type":"password","value":"%s","temporary":false}]}
            """.formatted(email, email, CURRENT)).headers().firstValue("Location").orElseThrow();
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private static HttpResponse<String> admin(String method, String path, String body) throws Exception {
        var http = HttpClient.newHttpClient();
        var login = http.send(HttpRequest.newBuilder(URI.create(base + "/realms/master/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(
                "grant_type=password&client_id=admin-cli&username=tc-admin&password=" + ADMIN_PASSWORD))
            .build(), HttpResponse.BodyHandlers.ofString());
        var response = http.send(HttpRequest.newBuilder(URI.create(base + "/admin/realms/sanigest" + path))
            .header("Authorization", "Bearer " + JSONObjectUtils.parse(login.body()).get("access_token"))
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode() / 100).as(method + " " + path).isEqualTo(2);
        return response;
    }

    private static String secret() {
        return UUID.randomUUID().toString() + UUID.randomUUID();
    }
}
