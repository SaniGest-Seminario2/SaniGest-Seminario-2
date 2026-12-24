"""Configuración por variables de entorno (mismos nombres que usa compose.yml)."""

from functools import lru_cache
from typing import Literal

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    port: int = Field(default=8092, alias="PORT")
    # Solo PLAINTEXT: TLS se añadirá al preparar producción.
    grpc_port: int = Field(default=50058, alias="ASSISTANT_GRPC_PORT")

    # --- Proveedor de IA. Sin clave el servicio arranca y responde "no disponible": no bloquea al resto. ---
    anthropic_api_key: str | None = Field(default=None, alias="ANTHROPIC_API_KEY", repr=False)
    # Solo desarrollo: servidor local compatible con la API de Claude (Ollama). Vacío: la API de Claude.
    base_url: str | None = Field(default=None, alias="ASSISTANT_BASE_URL")
    model: str = Field(default="claude-opus-5-6", alias="ASSISTANT_MODEL")
    effort: Literal["low", "medium", "high", "xhigh", "max"] = Field(default="low", alias="ASSISTANT_EFFORT")
    max_tokens: int = Field(default=16000, alias="ASSISTANT_MAX_TOKENS")
    # Vueltas modelo -> herramientas y consultas por pregunta: acotan el costo y el tiempo de una respuesta.
    max_rounds: int = Field(default=6, alias="ASSISTANT_MAX_ROUNDS")
    max_tool_calls: int = Field(default=12, alias="ASSISTANT_MAX_TOOL_CALLS")
    # Menor que el deadline del gateway (ASSISTANT_GRPC_TIMEOUT, 65 s).
    answer_timeout: float = Field(default=60.0, alias="ASSISTANT_ANSWER_TIMEOUT")

    # --- Límite de preguntas por usuario (en memoria: se reinicia con el servicio y es por instancia). ---
    questions_per_minute: int = Field(default=10, alias="ASSISTANT_QUESTIONS_PER_MINUTE")
    questions_per_day: int = Field(default=200, alias="ASSISTANT_QUESTIONS_PER_DAY")

    # --- Seguridad: las mismas reglas que libraries/security (docs/service-to-service-auth.md). ---
    keycloak_issuer_uri: str = Field(default="http://localhost:8080/realms/sanigest", alias="KEYCLOAK_ISSUER_URI")
    keycloak_jwk_set_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/certs", alias="KEYCLOAK_JWK_SET_URI")
    jwks_cache_seconds: int = Field(default=300, alias="ASSISTANT_JWKS_CACHE_SECONDS")
    api_audience: str = Field(default="sanigest-api", alias="SANIGEST_API_AUDIENCE")
    service_audience: str = Field(default="sanigest-assistant-service", alias="ASSISTANT_SERVICE_AUDIENCE")
    service_required_scope: str = Field(default="sanigest.assistant.delegated", alias="ASSISTANT_SERVICE_SCOPE")
    allowed_callers: str = Field(default="sanigest-gateway-service", alias="ASSISTANT_ALLOWED_CALLERS")

    # Credencial client credentials propia. El secreto no tiene valor por defecto.
    keycloak_token_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/token", alias="KEYCLOAK_TOKEN_URI")
    service_client_id: str = Field(default="sanigest-assistant-service", alias="ASSISTANT_SERVICE_CLIENT_ID")
    service_client_secret: str | None = Field(default=None, alias="ASSISTANT_SERVICE_CLIENT_SECRET", repr=False)

    # --- Servicios consultados ---
    company_grpc_target: str = Field(default="localhost:50051", alias="COMPANY_GRPC_TARGET")
    customer_grpc_target: str = Field(default="localhost:50053", alias="CUSTOMER_GRPC_TARGET")
    catalog_grpc_target: str = Field(default="localhost:50055", alias="CATALOG_GRPC_TARGET")
    billing_grpc_target: str = Field(default="localhost:50056", alias="BILLING_GRPC_TARGET")
    analytics_grpc_target: str = Field(default="localhost:50057", alias="ANALYTICS_GRPC_TARGET")
    backend_timeout: float = Field(default=8.0, alias="ASSISTANT_BACKEND_TIMEOUT")

    business_timezone: str = Field(default="America/Santo_Domingo", alias="ASSISTANT_BUSINESS_TIMEZONE")

    @property
    def callers(self) -> frozenset[str]:
        return frozenset(c.strip() for c in self.allowed_callers.split(",") if c.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
