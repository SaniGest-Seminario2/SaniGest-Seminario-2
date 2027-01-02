"""Validation of each call's two JWTs, with the same rules as ``libraries/security`` (Java).

- **User** (``authorization``): RS256 signature from the realm's JWKS, ``iss``, validity, ``typ=Bearer``, ``sub`` and
  ``aud`` contains ``sanigest-api`` (``AccessTokenValidator``).
- **Service** (``x-service-authorization``): same signature/issuer/validity checks, ``typ=Bearer``, ``aud`` contains
  this service's audience, ``azp`` present, required scope and ``azp`` among the allowed callers
  (``ServiceTokenValidator`` + ``ServiceAuthenticationInterceptor``).

A user token does not carry the service's audience and a service token does not carry ``sanigest-api``: neither works
in the other's place. Errors do not include claim values.
"""

import asyncio
from dataclasses import dataclass

import jwt

from app.config.settings import Settings

ACCESS_TOKEN_TYPE = "Bearer"


class TokenError(Exception):
    """Invalid token (UNAUTHENTICATED)."""


class CallerNotAllowed(Exception):
    """Valid service token, but without the scope or from a caller that is not allowed (PERMISSION_DENIED)."""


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
        except (jwt.PyJWTError, jwt.PyJWKClientError) as error:
            raise TokenError(type(error).__name__) from None
        if claims.get("typ") != ACCESS_TOKEN_TYPE:
            raise TokenError("not an access token")
        return claims

    def validate_user(self, token: str) -> UserIdentity:
        claims = self._decode(token, self._api_audience)
        subject = claims.get("sub")
        if not isinstance(subject, str) or not subject.strip():
            raise TokenError("missing sub")
        return UserIdentity(subject)

    def validate_service(self, token: str) -> ServiceIdentity:
        claims = self._decode(token, self._service_audience)
        azp = claims.get("azp")
        if not isinstance(azp, str) or not azp.strip():
            raise TokenError("missing azp")
        scopes = frozenset(part for part in str(claims.get("scope", "")).split(" ") if part)
        if self._required_scope not in scopes:
            raise CallerNotAllowed("scope")
        if azp not in self._callers:
            raise CallerNotAllowed("caller")
        return ServiceIdentity(azp, scopes)

    # PyJWT's JWKS client is synchronous (urllib): outside the event loop.
    async def validate_user_async(self, token: str) -> UserIdentity:
        return await asyncio.to_thread(self.validate_user, token)

    async def validate_service_async(self, token: str) -> ServiceIdentity:
        return await asyncio.to_thread(self.validate_service, token)


def extract_bearer_token(header: str | None) -> str | None:
    """The token of a ``Bearer <token>`` header; ``None`` if it is missing or does not have that shape."""
    if not header or not header.startswith("Bearer "):
        return None
    token = header[7:].strip()
    return token or None
