"""Configuración por variables de entorno (mismos nombres que usa compose.yml)."""

from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    port: int = Field(default=8091, alias="PORT")

    # libpq: postgresql://usuario:clave@host:5432/base. La clave llega aparte para no ponerla en la URL de compose.
    db_url: str = Field(default="postgresql://analytics@localhost:5432/sanigest_analytics", alias="ANALYTICS_DB_URL")
    db_password: str | None = Field(default=None, alias="ANALYTICS_DB_PASSWORD")
    db_pool_max: int = Field(default=5, alias="ANALYTICS_DB_POOL_MAX")
    # Espera a la base al arrancar: sin base el arranque falla y el contenedor se reinicia (como los servicios Spring).
    db_startup_timeout: float = Field(default=30.0, alias="ANALYTICS_DB_STARTUP_TIMEOUT")
    readiness_timeout: float = Field(default=2.0, alias="ANALYTICS_READINESS_TIMEOUT")

    kafka_enabled: bool = Field(default=True, alias="ANALYTICS_KAFKA_ENABLED")
    kafka_bootstrap_servers: str = Field(default="localhost:9092", alias="KAFKA_BOOTSTRAP_SERVERS")
    kafka_group_id: str = Field(default="analytics-service", alias="ANALYTICS_CONSUMER_GROUP")
    sales_topic: str = Field(default="billing.sales.v1", alias="BILLING_SALES_TOPIC")
    purchases_topic: str = Field(default="purchasing.purchases.v1", alias="PURCHASING_PURCHASES_TOPIC")
    product_costs_topic: str = Field(default="catalog.product-costs.v1", alias="CATALOG_PRODUCT_COSTS_TOPIC")
    kafka_max_records: int = Field(default=200, alias="ANALYTICS_KAFKA_MAX_RECORDS")
    kafka_poll_timeout_ms: int = Field(default=1000, alias="ANALYTICS_KAFKA_POLL_TIMEOUT_MS")
    # Reconexión al broker y reintento de un evento cuando falla la base: espera exponencial entre inicial y máxima.
    kafka_reconnect_max_backoff: float = Field(default=60.0, alias="ANALYTICS_KAFKA_RECONNECT_MAX_BACKOFF")
    retry_initial_backoff: float = Field(default=0.5, alias="ANALYTICS_RETRY_INITIAL_BACKOFF")
    retry_max_backoff: float = Field(default=30.0, alias="ANALYTICS_RETRY_MAX_BACKOFF")

    # --- gRPC (gateway -> analytics). Solo PLAINTEXT: TLS se añadirá al preparar producción. ---
    grpc_port: int = Field(default=50057, alias="ANALYTICS_GRPC_PORT")

    # --- Seguridad: las mismas reglas que libraries/security (docs/service-to-service-auth.md). ---
    # Issuer público (el que ven los navegadores) y JWKS por la red interna.
    keycloak_issuer_uri: str = Field(default="http://localhost:8080/realms/sanigest", alias="KEYCLOAK_ISSUER_URI")
    keycloak_jwk_set_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/certs", alias="KEYCLOAK_JWK_SET_URI")
    jwks_cache_seconds: int = Field(default=300, alias="ANALYTICS_JWKS_CACHE_SECONDS")
    # Audiencia obligatoria del JWT de usuario (mapper sanigest-api-audience del realm).
    api_audience: str = Field(default="sanigest-api", alias="SANIGEST_API_AUDIENCE")
    # Credencial de servicio entrante: audiencia y scope propios, y llamadores admitidos (todos los métodos).
    service_audience: str = Field(default="sanigest-analytics-service", alias="ANALYTICS_SERVICE_AUDIENCE")
    service_required_scope: str = Field(default="sanigest.analytics.delegated", alias="ANALYTICS_SERVICE_SCOPE")
    allowed_callers: str = Field(default="sanigest-gateway-service,sanigest-assistant-service",
                                 alias="ANALYTICS_ALLOWED_CALLERS")

    # Credencial client credentials propia (para llamar a Company Service). El secreto no tiene valor por defecto.
    keycloak_token_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/token", alias="KEYCLOAK_TOKEN_URI")
    service_client_id: str = Field(default="sanigest-analytics-service", alias="ANALYTICS_SERVICE_CLIENT_ID")
    service_client_secret: str | None = Field(default=None, alias="ANALYTICS_SERVICE_CLIENT_SECRET")

    # --- Autorización distribuida: CheckPermissions de Company Service (fail-closed). ---
    company_grpc_target: str = Field(default="localhost:50051", alias="COMPANY_GRPC_TARGET")
    company_grpc_timeout: float = Field(default=3.0, alias="COMPANY_GRPC_TIMEOUT")

    # --- Consultas del dashboard ---
    business_timezone: str = Field(default="America/Santo_Domingo", alias="ANALYTICS_BUSINESS_TIMEZONE")
    default_range_days: int = Field(default=30, alias="ANALYTICS_DEFAULT_RANGE_DAYS")
    max_range_days: int = Field(default=366, alias="ANALYTICS_MAX_RANGE_DAYS")

    @property
    def callers(self) -> frozenset[str]:
        return frozenset(c.strip() for c in self.allowed_callers.split(",") if c.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
