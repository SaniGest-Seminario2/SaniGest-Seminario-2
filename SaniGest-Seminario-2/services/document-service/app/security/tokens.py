"""Validation of the calling service's JWT, with the same rules as ``libraries/security`` (Java):
``ServiceTokenValidator`` + ``ServiceAuthenticationInterceptor``.

RS256 signature from the realm's JWKS, issuer, validity, ``typ=Bearer``, ``aud`` contains this service's audience,
``azp`` present, required scope and ``azp`` among the allowed callers. There is no user token: some documents are made
without a user (an email sent at night), and whoever owns the data has already checked the permission. Errors do not
include claim values.
"""

import asyncio

import jwt

from app.config.settings import Settings

ACCESS_TOKEN_TYPE = "Bearer"


class TokenError(Exception):
    """Invalid token (UNAUTHENTICATED)."""


class CallerNotAllowed(Exception):
    """Valid service token, but without the scope or from a caller that is not allowed (PERMISSION_DENIED)."""


class ServiceTokenValidator:
    def __init__(self, settings: Settings, jwks_client: jwt.PyJWKClient | None = None):
        self._issuer = settings.keycloak_issuer_uri
        self._audience = settings.service_audience
        self._required_scope = settings.service_required_scope
        self._callers = settings.callers
        self._jwks = jwks_client or jwt.PyJWKClient(
            settings.keycloak_jwk_set_uri, cache_keys=True, lifespan=settings.jwks_cache_seconds, timeout=5)

    def validate_token(self, token: str) -> str:
        """The calling service's client id."""
        try:
            key = self._jwks.get_signing_key_from_jwt(token)
            claims = jwt.decode(
                token, key.key, algorithms=["RS256"], audience=self._audience, issuer=self._issuer,
                options={"require": ["exp", "iss", "aud"]}, leeway=30,
            )
        except (jwt.PyJWTError, jwt.PyJWKClientError) as error:
            raise TokenError(type(error).__name__) from None
        if claims.get("typ") != ACCESS_TOKEN_TYPE:
            raise TokenError("not an access token")
        azp = claims.get("azp")
        if not isinstance(azp, str) or not azp.strip():
            raise TokenError("missing azp")
        if self._required_scope not in str(claims.get("scope", "")).split(" "):
            raise CallerNotAllowed("scope")
        if azp not in self._callers:
            raise CallerNotAllowed("caller")
        return azp

    # PyJWT's JWKS client is synchronous (urllib): outside the event loop.
    async def validate_async(self, token: str) -> str:
        return await asyncio.to_thread(self.validate_token, token)


def extract_bearer_token(header: str | None) -> str | None:
    """The token of a ``Bearer <token>`` header; ``None`` if it is missing or does not have that shape."""
    if not header or not header.startswith("Bearer "):
        return None
    token = header[7:].strip()
    return token or None
