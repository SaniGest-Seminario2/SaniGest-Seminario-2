"""Credencial client credentials propia (``x-service-authorization`` hacia otros servicios).

Equivale a ``ServiceTokenProvider`` de Java: pide el token a Keycloak, lo guarda hasta poco antes de que venza y lo
renueva bajo un candado (una sola petición aunque lleguen varias llamadas a la vez). El secreto nunca se registra.
"""

import asyncio
import time

import httpx

from app.config.settings import Settings

_RENEW_BEFORE_SECONDS = 30


class ServiceTokenError(Exception):
    pass


class ServiceTokenProvider:
    def __init__(self, settings: Settings, http: httpx.AsyncClient | None = None):
        if not settings.service_client_secret:
            raise ValueError("ANALYTICS_SERVICE_CLIENT_SECRET es obligatorio")
        self._uri = settings.keycloak_token_uri
        self._form = {
            "grant_type": "client_credentials",
            "client_id": settings.service_client_id,
            "client_secret": settings.service_client_secret,
        }
        self._http = http or httpx.AsyncClient(timeout=5)
        self._lock = asyncio.Lock()
        self._token: str | None = None
        self._expires_at = 0.0

    async def token(self) -> str:
        if self._token and time.monotonic() < self._expires_at:
            return self._token
        async with self._lock:
            if self._token and time.monotonic() < self._expires_at:
                return self._token
            try:
                response = await self._http.post(self._uri, data=self._form)
                response.raise_for_status()
                body = response.json()
                token, expires_in = body["access_token"], int(body.get("expires_in", 60))
            except (httpx.HTTPError, KeyError, ValueError) as e:
                raise ServiceTokenError(f"No se pudo obtener la credencial de servicio ({type(e).__name__})") from None
            self._token = token
            self._expires_at = time.monotonic() + max(expires_in - _RENEW_BEFORE_SECONDS, 1)
            return token

    async def close(self) -> None:
        await self._http.aclose()
