"""Validación de los dos JWT de cada llamada, con las mismas reglas que ``libraries/security`` (Java).

- **Usuario** (``authorization``): firma RS256 del JWKS del realm, ``iss``, vigencia, ``typ=Bearer``, ``sub`` y
  ``aud`` contiene ``sanigest-api`` (``AccessTokenValidator``).
- **Servicio** (``x-service-authorization``): mismas comprobaciones de firma/emisor/vigencia, ``typ=Bearer``, ``aud``
  contiene la audiencia de este servicio, ``azp`` presente, scope requerido y ``azp`` entre los llamadores admitidos
  (``ServiceTokenValidator`` + ``ServiceAuthenticationInterceptor``).

Un token de usuario no lleva la audiencia del servicio y un token de servicio no lleva ``sanigest-api``: ninguno sirve
en el lugar del otro. Los errores no incluyen valores de claims.
"""

import asyncio
from dataclasses import dataclass

import jwt

from app.config.settings import Settings

ACCESS_TOKEN_TYPE = "Bearer"


class TokenError(Exception):
    """Token inválido (UNAUTHENTICATED)."""


class CallerNotAllowed(Exception):
    """Token de servicio válido, pero sin scope o de un llamador no admitido (PERMISSION_DENIED)."""


@dataclass(frozen=True)
class ServiceIdentity:
    client_id: str
    scopes: frozenset[str]


@dataclass(frozen=True)
class UserIdentity:
    subject: str


class TokenValidator:
    def __init__(self, settings: Settings, jwks_client: jwt.PyJWKClient | None = None):
        self._issuer = settings.keycloak_issuer_uri
        self._api_audience = settings.api_audience
        self._service_audience = settings.service_audience
        self._required_scope = settings.service_required_scope
        self._callers = settings.callers
        self._jwks = jwks_client or jwt.PyJWKClient(
            settings.keycloak_jwk_set_uri, cache_keys=True, lifespan=settings.jwks_cache_seconds, timeout=5)

    def _decode(self, token: str, audience: str) -> dict:
        try:
            key = self._jwks.get_signing_key_from_jwt(token)
            claims = jwt.decode(
                token, key.key, algorithms=["RS256"], audience=audience, issuer=self._issuer,
                options={"require": ["exp", "iss", "aud"]}, leeway=30,
            )
        except (jwt.PyJWTError, jwt.PyJWKClientError) as e:
            raise TokenError(type(e).__name__) from None
        if claims.get("typ") != ACCESS_TOKEN_TYPE:
            raise TokenError("not an access token")
        return claims

    def validate_user(self, token: str) -> UserIdentity:
        claims = self._decode(token, self._api_audience)
        sub = claims.get("sub")
        if not isinstance(sub, str) or not sub.strip():
            raise TokenError("missing sub")
        return UserIdentity(sub)

    def validate_service(self, token: str) -> ServiceIdentity:
        claims = self._decode(token, self._service_audience)
        azp = claims.get("azp")
        if not isinstance(azp, str) or not azp.strip():
            raise TokenError("missing azp")
        scopes = frozenset(s for s in str(claims.get("scope", "")).split(" ") if s)
        if self._required_scope not in scopes:
            raise CallerNotAllowed("scope")
        if azp not in self._callers:
            raise CallerNotAllowed("caller")
        return ServiceIdentity(azp, scopes)

    # El cliente JWKS de PyJWT es síncrono (urllib): fuera del event loop.
    async def validate_user_async(self, token: str) -> UserIdentity:
        return await asyncio.to_thread(self.validate_user, token)

    async def validate_service_async(self, token: str) -> ServiceIdentity:
        return await asyncio.to_thread(self.validate_service, token)


def bearer(header: str | None) -> str | None:
    """El token de un header ``Bearer <token>``; ``None`` si falta o no tiene esa forma."""
    if not header or not header.startswith("Bearer "):
        return None
    token = header[7:].strip()
    return token or None
