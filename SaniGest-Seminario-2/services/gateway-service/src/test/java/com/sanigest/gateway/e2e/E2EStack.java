package com.sanigest.gateway.e2e;

import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Full isolated stack for the E2E scenarios.
 *
 * Ephemeral credentials, independent network, no volumes from the development environment.
 * The service containers are built after Keycloak starts, so that the real issuer URI (dynamic
 * port) can be injected.
 *
 * Activation: mvn verify -Dsanigest.e2e.images=true
 * Requires: docker compose build (all the images)
 */
public final class E2EStack implements AutoCloseable {

    // ---- Ephemeral credentials -----------------------------------------------------------------------
    public final String keycloakAdminPassword  = UUID.randomUUID().toString();
    public final String keycloakDbPassword     = UUID.randomUUID().toString();
    public final String userDbPassword         = UUID.randomUUID().toString();
    public final String companyDbPassword      = UUID.randomUUID().toString();
    public final String notificationDbPassword = UUID.randomUUID().toString();
    public final String gatewayClientSecret    = UUID.randomUUID().toString();
    public final String companyClientSecret    = UUID.randomUUID().toString();
    /** Services that the realm knows but that are not started here. */
    private final String unusedClientSecret    = UUID.randomUUID().toString();
    // TEST ONLY encryption key (bytes 0..31)
    public static final String TEST_INVITATION_KEY    = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    public static final String TEST_INVITATION_KEY_ID = "test-key-v1";

    /**
     * One of the services that take part in a sale or a purchase. They are configured alike: their own database, their own
     * identity in Keycloak and the address of the others. Each one ignores the addresses that it does not use.
     */
    private static final class BusinessService {
        final String name;
        final int httpPort;
        final String clientSecret = UUID.randomUUID().toString();
        final PostgreSQLContainer database;

        BusinessService(Network network, String name, int httpPort) {
            this.name = name;
            this.httpPort = httpPort;
            database = new PostgreSQLContainer("postgres:17")
                .withNetwork(network).withNetworkAliases(name + "-db")
                .withDatabaseName("sanigest_" + name).withUsername(name).withPassword(UUID.randomUUID().toString());
        }

        GenericContainer<?> container(Network network, String issuerUri, String jwkUri, String tokenUri) {
            String prefix = name.toUpperCase(java.util.Locale.ROOT);
            return new GenericContainer<>("sanigest-seminario-2-" + name + "-service:latest")
                .withNetwork(network).withNetworkAliases(name + "-service")
                .withExposedPorts(httpPort)
                .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
                .withEnv(prefix + "_DB_URL", "jdbc:postgresql://" + name + "-db:5432/sanigest_" + name)
                .withEnv(prefix + "_DB_USERNAME", name)
                .withEnv(prefix + "_DB_PASSWORD", database.getPassword())
                .withEnv(prefix + "_SERVICE_CLIENT_ID", "sanigest-" + name + "-service")
                .withEnv(prefix + "_SERVICE_CLIENT_SECRET", clientSecret)
                .withEnv("KAFKA_BOOTSTRAP_SERVERS", "kafka:19092")
                .withEnv("USER_GRPC_TARGET", "user-service:50052")
                .withEnv("COMPANY_GRPC_TARGET", "company-service:50051")
                .withEnv("CUSTOMER_GRPC_TARGET", "customer-service:50053")
                .withEnv("PURCHASING_GRPC_TARGET", "purchasing-service:50054")
                .withEnv("CATALOG_GRPC_TARGET", "catalog-service:50055")
                .withEnv("BILLING_GRPC_TARGET", "billing-service:50056")
                .withEnv("KEYCLOAK_TOKEN_URI", tokenUri)
                .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
                .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
                .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
                .waitingFor(ready(httpPort));
        }
    }

    /** All the services start at the same time and share the CPU: each one takes longer than on its own. */
    private static org.testcontainers.containers.wait.strategy.WaitStrategy ready(int httpPort) {
        return Wait.forHttp("/actuator/health/readiness").forPort(httpPort).forStatusCode(200)
            .withStartupTimeout(Duration.ofMinutes(5));
    }

    // ---- Isolated network ---------------------------------------------------------------------------------
    public final Network network = Network.newNetwork();

    // ---- Infrastructure (built in the constructor) ----------------------------------------------
    public final PostgreSQLContainer keycloakDb;
    public final GenericContainer<?>    mailpit;
    public final GenericContainer<?>    keycloak;
    public final KafkaContainer         kafka;
    public final PostgreSQLContainer userDb;
    public final PostgreSQLContainer companyDb;
    public final PostgreSQLContainer notificationDb;

    private final BusinessService customer   = new BusinessService(network, "customer", 8086);
    private final BusinessService purchasing = new BusinessService(network, "purchasing", 8087);
    private final BusinessService catalog    = new BusinessService(network, "catalog", 8088);
    private final BusinessService billing    = new BusinessService(network, "billing", 8089);
    private final List<BusinessService> business = List.of(customer, purchasing, catalog, billing);

    // ---- Services (built in start() once Keycloak's port is known) -----------------------
    private GenericContainer<?> configService;
    private GenericContainer<?> userService;
    private GenericContainer<?> companyService;
    private GenericContainer<?> notificationService;
    private GenericContainer<?> gatewayService;
    private List<GenericContainer<?>> businessServices = List.of();

    // ---- Public accessors --------------------------------------------------------------------------
    public GenericContainer<?> configService()      { return configService; }
    public GenericContainer<?> userService()        { return userService; }
    public GenericContainer<?> companyService()     { return companyService; }
    public GenericContainer<?> notificationService(){ return notificationService; }
    public GenericContainer<?> gatewayService()     { return gatewayService; }

    // ---- Mapped ports (available after start()) -------------------------------------------------
    public int    gatewayPort()   { return gatewayService.getMappedPort(8082); }
    public int    mailpitPort()   { return mailpit.getMappedPort(8025); }
    public int    keycloakPort()  { return KC_PORT; }
    /** Fixed port per run: the issuer (KC_HOSTNAME) must match for tokens issued through front and backchannel. */
    private static final int KC_PORT = freePort();
    private static int freePort() {
        try (var serverSocket = new java.net.ServerSocket(0)) { return serverSocket.getLocalPort(); }
        catch (java.io.IOException exception) { throw new java.io.UncheckedIOException(exception); }
    }
    public String gatewayBase()   { return "http://localhost:" + gatewayPort(); }
    public String keycloakBase()  { return "http://localhost:" + keycloakPort(); }
    public String issuer()        { return keycloakBase() + "/realms/sanigest"; }
    public String mailpitBase()   { return "http://localhost:" + mailpitPort(); }

    public E2EStack() {
        Path root      = Path.of("../..").toAbsolutePath().normalize();
        Path infraKc   = root.resolve("infrastructure/keycloak");

        keycloakDb = new PostgreSQLContainer("postgres:17")
            .withNetwork(network).withNetworkAliases("keycloak-db")
            .withDatabaseName("keycloak").withUsername("keycloak").withPassword(keycloakDbPassword);

        mailpit = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withNetwork(network).withNetworkAliases("mailpit")
            .withExposedPorts(8025)
            .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200)
                .withStartupTimeout(Duration.ofSeconds(30)));

        keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")
            .withNetwork(network).withNetworkAliases("keycloak")
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_DB", "postgres")
            .withEnv("KC_DB_URL", "jdbc:postgresql://keycloak-db:5432/keycloak")
            .withEnv("KC_DB_USERNAME", "keycloak")
            .withEnv("KC_DB_PASSWORD", keycloakDbPassword)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "e2e-admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", keycloakAdminPassword)
            .withEnv("KC_HEALTH_ENABLED", "true")
            .withEnv("KC_HTTP_PORT", String.valueOf(KC_PORT))
            .withEnv("KC_HOSTNAME", "http://localhost:" + KC_PORT)
            .withEnv("KC_HOSTNAME_BACKCHANNEL_DYNAMIC", "true")
            .withCreateContainerCmdModifier(createContainerCmd -> createContainerCmd.getHostConfig().withPortBindings(
                com.github.dockerjava.api.model.PortBinding.parse("127.0.0.1:" + KC_PORT + ":" + KC_PORT),
                com.github.dockerjava.api.model.PortBinding.parse("127.0.0.1::9000")))
            .withFileSystemBind(infraKc.resolve("realm-sanigest.json").toString(),
                "/opt/keycloak/data/import/sanigest-realm.json", BindMode.READ_ONLY)
            .withFileSystemBind(infraKc.resolve("themes/sanigest").toString(),
                "/opt/keycloak/themes/sanigest", BindMode.READ_ONLY)
            .withExposedPorts(KC_PORT, 9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(4)));

        kafka = new KafkaContainer("apache/kafka:4.1.1")
            .withNetwork(network).withNetworkAliases("kafka").withListener("kafka:19092");

        userDb = new PostgreSQLContainer("postgres:17")
            .withNetwork(network).withNetworkAliases("user-db")
            .withDatabaseName("sanigest_user").withUsername("user_service").withPassword(userDbPassword);

        companyDb = new PostgreSQLContainer("postgres:17")
            .withNetwork(network).withNetworkAliases("company-db")
            .withDatabaseName("sanigest_company").withUsername("company").withPassword(companyDbPassword);

        notificationDb = new PostgreSQLContainer("postgres:17")
            .withNetwork(network).withNetworkAliases("notification-db")
            .withDatabaseName("sanigest_notification").withUsername("notification_service")
            .withPassword(notificationDbPassword);
    }

    /**
     * Starts the full stack in the right order.
     * The service containers are built here, once Keycloak's port is known.
     */
    public void start() throws Exception {
        Path root       = Path.of("../..").toAbsolutePath().normalize();
        Path configData = root.resolve("config-data");

        // 1. Infrastructure, all at once. Only Keycloak waits for another one: its database.
        keycloak.dependsOn(keycloakDb);
        Startables.deepStart(Stream.concat(Stream.of(keycloak, mailpit, kafka, userDb, companyDb, notificationDb),
            business.stream().map(service -> service.database))).join();

        // 2. Addresses of Keycloak
        String publicUrl = "http://localhost:" + KC_PORT;
        String issuerUri = publicUrl + "/realms/sanigest";
        String jwkUri    = "http://keycloak:" + KC_PORT + "/realms/sanigest/protocol/openid-connect/certs";
        String tokenUri  = "http://keycloak:" + KC_PORT + "/realms/sanigest/protocol/openid-connect/token";

        // 3. Provisioning of the service clients with ephemeral secrets; it runs in step 5
        // Same provisioning as the real environment (infrastructure/keycloak/provision-realm.sh): service scopes,
        // audience mappers and confidential clients with ephemeral secrets through environment variables.
        // It starts one JVM per call, some 200: these options save a third of its minutes.
        var provisioner = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")
            .withNetwork(network)
            .withCreateContainerCmdModifier(createContainerCmd -> createContainerCmd.withEntrypoint("/bin/bash",
                "/opt/sanigest/provision-realm.sh"))
            .withEnv("KC_OPTS", "-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:+AutoCreateSharedArchive"
                + " -XX:SharedArchiveFile=/tmp/kcadm.jsa -Xlog:disable -Xlog:all=off")
            .withEnv("KEYCLOAK_URL", "http://keycloak:" + KC_PORT)
            .withEnv("KEYCLOAK_ADMIN_USERNAME", "e2e-admin")
            .withEnv("KEYCLOAK_ADMIN_PASSWORD", keycloakAdminPassword)
            .withEnv("GATEWAY_SERVICE_CLIENT_SECRET", gatewayClientSecret)
            .withEnv("COMPANY_SERVICE_CLIENT_SECRET", companyClientSecret)
            // The script requires every service's secret, even if they are not started here.
            .withEnv("CUSTOMER_SERVICE_CLIENT_SECRET", customer.clientSecret)
            .withEnv("PURCHASING_SERVICE_CLIENT_SECRET", purchasing.clientSecret)
            .withEnv("CATALOG_SERVICE_CLIENT_SECRET", catalog.clientSecret)
            .withEnv("BILLING_SERVICE_CLIENT_SECRET", billing.clientSecret)
            .withEnv("ANALYTICS_SERVICE_CLIENT_SECRET", unusedClientSecret)
            .withEnv("ASSISTANT_SERVICE_CLIENT_SECRET", unusedClientSecret)
            .withEnv("USER_SERVICE_CLIENT_SECRET", unusedClientSecret)
            .withFileSystemBind(root.resolve("infrastructure/keycloak/provision-realm.sh").toString(),
                "/opt/sanigest/provision-realm.sh", BindMode.READ_ONLY)
            .withStartupCheckStrategy(new org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy()
                .withTimeout(Duration.ofMinutes(8)));

        // 4. Build service containers with a known issuer
        configService = new GenericContainer<>("sanigest-seminario-2-config-service:latest")
            .withNetwork(network).withNetworkAliases("config-service")
            .withExposedPorts(8081)
            .withEnv("CONFIG_DATA_LOCATION", "file:/config-data/")
            .withEnv("SPRING_PROFILES_ACTIVE", "native")
            .withCopyFileToContainer(MountableFile.forHostPath(configData), "/config-data/")
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8081).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(2)));

        userService = new GenericContainer<>("sanigest-seminario-2-user-service:latest")
            .withNetwork(network).withNetworkAliases("user-service")
            .withExposedPorts(8084, 50052)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("USER_DB_URL", "jdbc:postgresql://user-db:5432/sanigest_user")
            .withEnv("USER_DB_USERNAME", "user_service")
            .withEnv("USER_DB_PASSWORD", userDbPassword)
            .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
            .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
            .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
            .waitingFor(ready(8084));

        companyService = new GenericContainer<>("sanigest-seminario-2-company-service:latest")
            .withNetwork(network).withNetworkAliases("company-service")
            .withExposedPorts(8083, 50051)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("COMPANY_DB_URL", "jdbc:postgresql://company-db:5432/sanigest_company")
            .withEnv("COMPANY_DB_USERNAME", "company")
            .withEnv("COMPANY_DB_PASSWORD", companyDbPassword)
            .withEnv("USER_GRPC_TARGET", "user-service:50052")
            .withEnv("KAFKA_BOOTSTRAP_SERVERS", "kafka:19092")
            .withEnv("INVITATION_ENCRYPTION_KEY", TEST_INVITATION_KEY)
            .withEnv("INVITATION_ENCRYPTION_KEY_ID", TEST_INVITATION_KEY_ID)
            .withEnv("COMPANY_SERVICE_CLIENT_ID", "sanigest-company-service")
            .withEnv("COMPANY_SERVICE_CLIENT_SECRET", companyClientSecret)
            .withEnv("KEYCLOAK_TOKEN_URI", tokenUri)
            .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
            .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
            .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
            .withEnv("OUTBOX_PUBLISHER_ENABLED", "true")
            .withEnv("COMPANY_INVITATION_RESEND_COOLDOWN", "1s")
            .waitingFor(ready(8083));

        notificationService = new GenericContainer<>("sanigest-seminario-2-notification-service:latest")
            .withNetwork(network).withNetworkAliases("notification-service")
            .withExposedPorts(8085)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("NOTIFICATION_DB_URL", "jdbc:postgresql://notification-db:5432/sanigest_notification")
            .withEnv("NOTIFICATION_DB_USERNAME", "notification_service")
            .withEnv("NOTIFICATION_DB_PASSWORD", notificationDbPassword)
            .withEnv("KAFKA_BOOTSTRAP_SERVERS", "kafka:19092")
            .withEnv("NOTIFICATION_MAIL_ENABLED", "true")
            .withEnv("NOTIFICATION_SMTP_HOST", "mailpit")
            .withEnv("NOTIFICATION_DELIVERY_ENABLED", "true")
            .withEnv("NOTIFICATION_DELIVERY_POLL_INTERVAL", "500ms")
            .withEnv("NOTIFICATION_INVITATION_DECRYPTION_ENABLED", "true")
            .withEnv("INVITATION_ENCRYPTION_KEY", TEST_INVITATION_KEY)
            .withEnv("INVITATION_ENCRYPTION_KEY_ID", TEST_INVITATION_KEY_ID)
            .withEnv("SANIGEST_FRONTEND_BASE_URL", "http://localhost:3000")
            .waitingFor(ready(8085));

        gatewayService = new GenericContainer<>("sanigest-seminario-2-gateway-service:latest")
            .withNetwork(network).withNetworkAliases("gateway-service")
            .withExposedPorts(8082)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("COMPANY_GRPC_TARGET", "company-service:50051")
            .withEnv("USER_GRPC_TARGET", "user-service:50052")
            .withEnv("CUSTOMER_GRPC_TARGET", "customer-service:50053")
            .withEnv("PURCHASING_GRPC_TARGET", "purchasing-service:50054")
            .withEnv("CATALOG_GRPC_TARGET", "catalog-service:50055")
            .withEnv("BILLING_GRPC_TARGET", "billing-service:50056")
            .withEnv("GATEWAY_SERVICE_CLIENT_ID", "sanigest-gateway-service")
            .withEnv("GATEWAY_SERVICE_CLIENT_SECRET", gatewayClientSecret)
            .withEnv("KEYCLOAK_TOKEN_URI", tokenUri)
            .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
            .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
            .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
            .waitingFor(ready(8082));

        businessServices = business.stream()
            .<GenericContainer<?>>map(service -> service.container(network, issuerUri, jwkUri, tokenUri)).toList();

        // 5. Configuration first: no service starts without it. The rest go at once, because they only look for each
        //    other and for Keycloak when they are called; meanwhile Keycloak is provisioned, the longest wait.
        var services = Stream.concat(Stream.of(userService, companyService, notificationService, gatewayService),
            businessServices.stream()).toList();
        services.forEach(E2EStack::small);
        services.forEach(E2EStack::logTo);
        configService.start();
        Startables.deepStart(Stream.concat(services.stream(), Stream.of(provisioner))).join();
        provisioner.stop();
        String adminToken = E2EHttp.adminToken(publicUrl, "e2e-admin", keycloakAdminPassword);
        E2EHttp.configureRealmSmtp(publicUrl, adminToken, "mailpit", 1025);
    }

    /** Twenty containers on one machine: a small heap, and the quick compiler, which halves the CPU used to start. */
    private static void small(GenericContainer<?> service) {
        service.withEnv("JAVA_TOOL_OPTIONS", "-Xmx256m -XX:TieredStopAtLevel=1 -XX:+UseSerialGC");
    }

    @Override
    public void close() {
        safeStop(gatewayService);
        businessServices.forEach(E2EStack::safeStop);
        safeStop(notificationService);
        safeStop(companyService);
        safeStop(userService);
        safeStop(configService);
        safeStop(kafka);
        safeStop(keycloak);
        business.forEach(service -> safeStop(service.database));
        safeStop(notificationDb);
        safeStop(companyDb);
        safeStop(userDb);
        safeStop(keycloakDb);
        safeStop(mailpit);
        try { network.close(); } catch (Exception ignored) {}
    }

    private static void safeStop(GenericContainer<?> genericContainer) {
        try { if (genericContainer != null
            && genericContainer.isRunning()) genericContainer.stop(); } catch (Exception ignored) {}
    }

    /** Dumps the container's output to target/e2e-logs/ as evidence; the service logs contain no secrets. */
    private static void logTo(GenericContainer<?> genericContainer) {
        try {
            Path directory = Path.of("target", "e2e-logs");
            java.nio.file.Files.createDirectories(directory);
            Path file = directory.resolve(genericContainer.getDockerImageName().replaceAll("[^a-z-]", "_") + ".log");
            var out = java.nio.file.Files.newBufferedWriter(file);
            genericContainer.withLogConsumer(frame -> {
                try {
                    if (frame.getType() == org.testcontainers.containers.output.OutputFrame.OutputType.END) { out.close(); return; }
                    out.write(frame.getUtf8String()); out.flush();
                } catch (java.io.IOException ignored) { }
            });
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
    }
}
