"""Configuration through environment variables (same names that compose.yml uses)."""

from functools import lru_cache
from typing import Literal

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    port: int = Field(default=8092, alias="PORT")
    # PLAINTEXT only: TLS will be added when preparing production.
    grpc_port: int = Field(default=50058, alias="ASSISTANT_GRPC_PORT")

    # --- AI provider. Without a key the service starts and answers "unavailable": it does not block the rest. ---
    anthropic_api_key: str | None = Field(default=None, alias="ANTHROPIC_API_KEY", repr=False)
    # Development only: local server compatible with the Claude API (Ollama). Empty: the Claude API.
    base_url: str | None = Field(default=None, alias="ASSISTANT_BASE_URL")
    model: str = Field(default="claude-opus-5-6", alias="ASSISTANT_MODEL")
    effort: Literal["low", "medium", "high", "xhigh", "max"] = Field(default="low", alias="ASSISTANT_EFFORT")
    max_tokens: int = Field(default=16000, alias="ASSISTANT_MAX_TOKENS")
    # Model -> tools rounds and queries per question: they bound the cost and the time of an answer.
    max_rounds: int = Field(default=6, alias="ASSISTANT_MAX_ROUNDS")
    max_tool_calls: int = Field(default=12, alias="ASSISTANT_MAX_TOOL_CALLS")
    # Lower than the gateway's deadline (ASSISTANT_GRPC_TIMEOUT, 65 s).
    answer_timeout: float = Field(default=60.0, alias="ASSISTANT_ANSWER_TIMEOUT")

    # --- Question limit per user (in memory: it resets with the service and is per instance). ---
    questions_per_minute: int = Field(default=10, alias="ASSISTANT_QUESTIONS_PER_MINUTE")
    questions_per_day: int = Field(default=200, alias="ASSISTANT_QUESTIONS_PER_DAY")

    # --- Security: the same rules as libraries/security (docs/service-to-service-auth.md). ---
    keycloak_issuer_uri: str = Field(default="http://localhost:8080/realms/sanigest", alias="KEYCLOAK_ISSUER_URI")
    keycloak_jwk_set_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/certs", alias="KEYCLOAK_JWK_SET_URI")
    jwks_cache_seconds: int = Field(default=300, alias="ASSISTANT_JWKS_CACHE_SECONDS")
    api_audience: str = Field(default="sanigest-api", alias="SANIGEST_API_AUDIENCE")
    service_audience: str = Field(default="sanigest-assistant-service", alias="ASSISTANT_SERVICE_AUDIENCE")
    service_required_scope: str = Field(default="sanigest.assistant.delegated", alias="ASSISTANT_SERVICE_SCOPE")
    allowed_callers: str = Field(default="sanigest-gateway-service", alias="ASSISTANT_ALLOWED_CALLERS")

    # Its own client credentials. The secret has no default value.
    keycloak_token_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/token", alias="KEYCLOAK_TOKEN_URI")
    service_client_id: str = Field(default="sanigest-assistant-service", alias="ASSISTANT_SERVICE_CLIENT_ID")
    service_client_secret: str | None = Field(default=None, alias="ASSISTANT_SERVICE_CLIENT_SECRET", repr=False)

    # --- Services queried ---
    company_grpc_target: str = Field(default="localhost:50051", alias="COMPANY_GRPC_TARGET")
    customer_grpc_target: str = Field(default="localhost:50053", alias="CUSTOMER_GRPC_TARGET")
    catalog_grpc_target: str = Field(default="localhost:50055", alias="CATALOG_GRPC_TARGET")
    billing_grpc_target: str = Field(default="localhost:50056", alias="BILLING_GRPC_TARGET")
    analytics_grpc_target: str = Field(default="localhost:50057", alias="ANALYTICS_GRPC_TARGET")
    backend_timeout: float = Field(default=8.0, alias="ASSISTANT_BACKEND_TIMEOUT")

    business_timezone: str = Field(default="America/Santo_Domingo", alias="ASSISTANT_BUSINESS_TIMEZONE")

    @property
    def callers(self) -> frozenset[str]:
        return frozenset(part.strip() for part in self.allowed_callers.split(",") if part.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
