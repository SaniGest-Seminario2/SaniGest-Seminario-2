"""Configuration through environment variables (same names that compose.yml uses)."""

from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    port: int = Field(default=8095, alias="PORT")
    # PLAINTEXT only: TLS will be added when preparing production.
    grpc_port: int = Field(default=50061, alias="DOCUMENT_GRPC_PORT")

    # --- Limits of a document (the contract states them) ---
    max_data_bytes: int = Field(default=5 * 1024 * 1024, alias="DOCUMENT_MAX_DATA_BYTES")
    max_pages: int = Field(default=200, alias="DOCUMENT_MAX_PAGES")
    # Includes the wait for its turn.
    timeout_seconds: float = Field(default=30.0, alias="DOCUMENT_TIMEOUT_SECONDS")
    # Each one is a process that uses a whole core and about 100 MB, or 800 MB with 200 pages.
    max_parallel: int = Field(default=2, alias="DOCUMENT_MAX_PARALLEL")

    # --- Security: the same rules as libraries/security (docs/service-to-service-auth.md). ---
    # Public issuer (the one browsers see) and JWKS over the internal network.
    keycloak_issuer_uri: str = Field(default="http://localhost:8080/realms/sanigest", alias="KEYCLOAK_ISSUER_URI")
    keycloak_jwk_set_uri: str = Field(
        default="http://localhost:8080/realms/sanigest/protocol/openid-connect/certs", alias="KEYCLOAK_JWK_SET_URI")
    jwks_cache_seconds: int = Field(default=300, alias="DOCUMENT_JWKS_CACHE_SECONDS")
    # Incoming service credential: its own audience and scope, and the allowed callers.
    service_audience: str = Field(default="sanigest-document-service", alias="DOCUMENT_SERVICE_AUDIENCE")
    service_required_scope: str = Field(default="sanigest.document.internal", alias="DOCUMENT_SERVICE_SCOPE")
    allowed_callers: str = Field(default="sanigest-gateway-service", alias="DOCUMENT_ALLOWED_CALLERS")

    @property
    def callers(self) -> frozenset[str]:
        return frozenset(part.strip() for part in self.allowed_callers.split(",") if part.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
