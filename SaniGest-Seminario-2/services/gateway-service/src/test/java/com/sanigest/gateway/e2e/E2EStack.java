package com.sanigest.gateway.e2e;

import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/**
 * Stack completo aislado para los 21 escenarios E2E.
 *
 * Credenciales efímeras, red independiente, sin volúmenes del entorno de desarrollo.
 * Los contenedores de servicios se construyen después de que Keycloak arranca,
 * para poder inyectar el issuer URI real (puerto dinámico).
 *
 * Activación: mvn verify -Dsanigest.e2e.images=true
 * Requiere: docker compose build (todas las imágenes)
 */
public final class E2EStack implements AutoCloseable {

    // ---- Credenciales efímeras -----------------------------------------------------------------------
    public final String keycloakAdminPassword  = UUID.randomUUID().toString();
    public final String keycloakDbPassword     = UUID.randomUUID().toString();
    public final String userDbPassword         = UUID.randomUUID().toString();
    public final String companyDbPassword      = UUID.randomUUID().toString();
    public final String notificationDbPassword = UUID.randomUUID().toString();
    public final String gatewayClientSecret    = UUID.randomUUID().toString();
    public final String companyClientSecret    = UUID.randomUUID().toString();
    /** Servicios que el realm conoce pero que esta suite no autentica. */
    private final String unusedClientSecret    = UUID.randomUUID().toString();
    // Clave de cifrado SOLO DE PRUEBA (bytes 0..31)
    public static final String TEST_INVITATION_KEY    = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    public static final String TEST_INVITATION_KEY_ID = "test-key-v1";

    // ---- Red aislada ---------------------------------------------------------------------------------
    public final Network network = Network.newNetwork();

    // ---- Infraestructura (construida en el constructor) ----------------------------------------------
    public final PostgreSQLContainer keycloakDb;
    public final GenericContainer<?>    mailpit;
    public final GenericContainer<?>    keycloak;
    public final KafkaContainer         kafka;
    public final PostgreSQLContainer userDb;
    public final PostgreSQLContainer companyDb;
    public final PostgreSQLContainer notificationDb;

    // ---- Servicios (construidos en start() tras conocer el puerto de Keycloak) -----------------------
    private GenericContainer<?> configService;
    private GenericContainer<?> eurekaService;
    private GenericContainer<?> userService;
    private GenericContainer<?> companyService;
    private GenericContainer<?> notificationService;
    private GenericContainer<?> gatewayService;

    // ---- Accesores públicos --------------------------------------------------------------------------
    public GenericContainer<?> configService()      { return configService; }
    public GenericContainer<?> eurekaService()      { return eurekaService; }
    public GenericContainer<?> userService()        { return userService; }
    public GenericContainer<?> companyService()     { return companyService; }
    public GenericContainer<?> notificationService(){ return notificationService; }
    public GenericContainer<?> gatewayService()     { return gatewayService; }

    // ---- Puertos mapeados (disponibles tras start()) -------------------------------------------------
    public int    gatewayPort()   { return gatewayService.getMappedPort(8082); }
    public int    mailpitPort()   { return mailpit.getMappedPort(8025); }
    public int    keycloakPort()  { return KC_PORT; }
    /** Puerto fijo por ejecución: el issuer (KC_HOSTNAME) debe coincidir para tokens emitidos por front y backchannel. */
    private static final int KC_PORT = freePort();
    private static int freePort() {
        try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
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
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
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
     * Arranca el stack completo en orden correcto.
     * Los contenedores de servicios se construyen aquí, después de conocer el puerto de Keycloak.
     */
    public void start() throws Exception {
        Path root       = Path.of("../..").toAbsolutePath().normalize();
        Path configData = root.resolve("config-data");

        // 1. Infraestructura base
        keycloakDb.start();
        mailpit.start();
        kafka.start();
        userDb.start();
        companyDb.start();
        notificationDb.start();

        // 2. Keycloak
        keycloak.start();
        String publicUrl = "http://localhost:" + KC_PORT;
        String issuerUri = publicUrl + "/realms/sanigest";
        String jwkUri    = "http://keycloak:" + KC_PORT + "/realms/sanigest/protocol/openid-connect/certs";
        String tokenUri  = "http://keycloak:" + KC_PORT + "/realms/sanigest/protocol/openid-connect/token";

        // 3. Provisionar clientes de servicio con secretos efímeros
        String adminToken = E2EHttp.adminToken(publicUrl, "e2e-admin", keycloakAdminPassword);
        // Mismo aprovisionamiento que el entorno real (infrastructure/keycloak/provision-realm.sh): scopes de
        // servicio, mappers de audiencia y clientes confidenciales con secretos efímeros por variable de entorno.
        try (var provisioner = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")
                .withNetwork(network)
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("/bin/bash", "/opt/sanigest/provision-realm.sh"))
                .withEnv("KEYCLOAK_URL", "http://keycloak:" + KC_PORT)
                .withEnv("KEYCLOAK_ADMIN_USERNAME", "e2e-admin")
                .withEnv("KEYCLOAK_ADMIN_PASSWORD", keycloakAdminPassword)
                .withEnv("GATEWAY_SERVICE_CLIENT_SECRET", gatewayClientSecret)
                .withEnv("COMPANY_SERVICE_CLIENT_SECRET", companyClientSecret)
                // El script exige el secreto de todos los servicios, aunque estos no se arranquen aquí.
                .withEnv("CUSTOMER_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("PURCHASING_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("CATALOG_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("BILLING_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("ANALYTICS_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("ASSISTANT_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withEnv("USER_SERVICE_CLIENT_SECRET", unusedClientSecret)
                .withFileSystemBind(root.resolve("infrastructure/keycloak/provision-realm.sh").toString(),
                    "/opt/sanigest/provision-realm.sh", BindMode.READ_ONLY)
                .withStartupCheckStrategy(new org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy()
                    .withTimeout(Duration.ofMinutes(8)))) {
            provisioner.start();
        }
        E2EHttp.configureRealmSmtp(publicUrl, adminToken, "mailpit", 1025);

        // 4. Construir contenedores de servicios con issuer conocido
        configService = new GenericContainer<>("sanigest-seminario-2-config-service:latest")
            .withNetwork(network).withNetworkAliases("config-service")
            .withExposedPorts(8081)
            .withEnv("CONFIG_DATA_LOCATION", "file:/config-data/")
            .withEnv("SPRING_PROFILES_ACTIVE", "native")
            .withCopyFileToContainer(MountableFile.forHostPath(configData.resolve("gateway-service.yml")),
                "/config-data/gateway-service.yml")
            .withCopyFileToContainer(MountableFile.forHostPath(configData.resolve("user-service.yml")),
                "/config-data/user-service.yml")
            .withCopyFileToContainer(MountableFile.forHostPath(configData.resolve("company-service.yml")),
                "/config-data/company-service.yml")
            .withCopyFileToContainer(MountableFile.forHostPath(configData.resolve("notification-service.yml")),
                "/config-data/notification-service.yml")
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8081).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(2)));

        eurekaService = new GenericContainer<>("sanigest-seminario-2-eureka-service:latest")
            .withNetwork(network).withNetworkAliases("eureka-service")
            .withExposedPorts(8761)
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8761).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(2)));

        userService = new GenericContainer<>("sanigest-seminario-2-user-service:latest")
            .withNetwork(network).withNetworkAliases("user-service")
            .withExposedPorts(8084, 50052)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("EUREKA_URL", "http://eureka-service:8761/eureka/")
            .withEnv("USER_DB_URL", "jdbc:postgresql://user-db:5432/sanigest_user")
            .withEnv("USER_DB_USERNAME", "user_service")
            .withEnv("USER_DB_PASSWORD", userDbPassword)
            .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
            .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
            .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8084).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(3)));

        companyService = new GenericContainer<>("sanigest-seminario-2-company-service:latest")
            .withNetwork(network).withNetworkAliases("company-service")
            .withExposedPorts(8083, 50051)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("EUREKA_URL", "http://eureka-service:8761/eureka/")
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
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8083).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(3)));

        notificationService = new GenericContainer<>("sanigest-seminario-2-notification-service:latest")
            .withNetwork(network).withNetworkAliases("notification-service")
            .withExposedPorts(8085)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("EUREKA_URL", "http://eureka-service:8761/eureka/")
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
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8085).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(3)));

        gatewayService = new GenericContainer<>("sanigest-seminario-2-gateway-service:latest")
            .withNetwork(network).withNetworkAliases("gateway-service")
            .withExposedPorts(8082)
            .withEnv("CONFIG_SERVER_URL", "http://config-service:8081")
            .withEnv("EUREKA_URL", "http://eureka-service:8761/eureka/")
            .withEnv("COMPANY_GRPC_TARGET", "company-service:50051")
            .withEnv("USER_GRPC_TARGET", "user-service:50052")
            .withEnv("GATEWAY_SERVICE_CLIENT_ID", "sanigest-gateway-service")
            .withEnv("GATEWAY_SERVICE_CLIENT_SECRET", gatewayClientSecret)
            .withEnv("KEYCLOAK_TOKEN_URI", tokenUri)
            .withEnv("KEYCLOAK_ISSUER_URI", issuerUri)
            .withEnv("KEYCLOAK_JWK_SET_URI", jwkUri)
            .withEnv("GRPC_TLS_MODE", "PLAINTEXT")
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8082).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(3)));

        // 5. Config + Eureka
        for (var c : java.util.List.of(userService, companyService, notificationService, gatewayService)) logTo(c);
        configService.start();
        eurekaService.start();

        // 6. Servicios de negocio
        userService.start();
        companyService.start();
        notificationService.start();

        // 7. Gateway (último)
        gatewayService.start();
    }

    @Override
    public void close() {
        safeStop(gatewayService);
        safeStop(notificationService);
        safeStop(companyService);
        safeStop(userService);
        safeStop(eurekaService);
        safeStop(configService);
        safeStop(kafka);
        safeStop(keycloak);
        safeStop(notificationDb);
        safeStop(companyDb);
        safeStop(userDb);
        safeStop(keycloakDb);
        safeStop(mailpit);
        try { network.close(); } catch (Exception ignored) {}
    }

    private static void safeStop(GenericContainer<?> c) {
        try { if (c != null && c.isRunning()) c.stop(); } catch (Exception ignored) {}
    }

    /** Vuelca la salida del contenedor a target/e2e-logs/ como evidencia; los logs de servicio no contienen secretos. */
    private static void logTo(GenericContainer<?> c) {
        try {
            Path dir = Path.of("target", "e2e-logs");
            java.nio.file.Files.createDirectories(dir);
            Path file = dir.resolve(c.getDockerImageName().replaceAll("[^a-z-]", "_") + ".log");
            var out = java.nio.file.Files.newBufferedWriter(file);
            c.withLogConsumer(frame -> {
                try {
                    if (frame.getType() == org.testcontainers.containers.output.OutputFrame.OutputType.END) { out.close(); return; }
                    out.write(frame.getUtf8String()); out.flush();
                } catch (java.io.IOException ignored) { }
            });
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
