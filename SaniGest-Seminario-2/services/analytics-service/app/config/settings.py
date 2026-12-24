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
    kafka_max_records: int = Field(default=200, alias="ANALYTICS_KAFKA_MAX_RECORDS")
    kafka_poll_timeout_ms: int = Field(default=1000, alias="ANALYTICS_KAFKA_POLL_TIMEOUT_MS")
    # Reconexión al broker y reintento de un evento cuando falla la base: espera exponencial entre inicial y máxima.
    kafka_reconnect_max_backoff: float = Field(default=60.0, alias="ANALYTICS_KAFKA_RECONNECT_MAX_BACKOFF")
    retry_initial_backoff: float = Field(default=0.5, alias="ANALYTICS_RETRY_INITIAL_BACKOFF")
    retry_max_backoff: float = Field(default=30.0, alias="ANALYTICS_RETRY_MAX_BACKOFF")


@lru_cache
def get_settings() -> Settings:
    return Settings()
