"""Emisor de JWT de prueba (RS256) y un JWKS falso: mismos claims que pone Keycloak."""

import time
import uuid
from dataclasses import dataclass

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa

from app.config.settings import Settings

ISSUER = "http://localhost:8080/realms/sanigest"
SETTINGS = Settings(KEYCLOAK_ISSUER_URI=ISSUER, ANALYTICS_SERVICE_CLIENT_SECRET="x" * 32)

_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
_OTHER_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


@dataclass
class _SigningKey:
    key: object


class FakeJwks:
    """Sustituye a ``jwt.PyJWKClient``: siempre devuelve la clave pública del emisor de prueba."""

    def get_signing_key_from_jwt(self, token: str) -> _SigningKey:
        return _SigningKey(_KEY.public_key())


def _sign(claims: dict, key=_KEY) -> str:
    now = int(time.time())
    base = {"iss": ISSUER, "iat": now, "exp": now + 300, "jti": str(uuid.uuid4()), "typ": "Bearer"}
    return jwt.encode({**base, **claims}, key, algorithm="RS256", headers={"kid": "test"})


def user_token(**overrides) -> str:
    return _sign({"sub": "6f1c2d3e-0000-4000-8000-000000000001", "aud": ["sanigest-api", "account"],
                  "azp": "sanigest-local", **overrides})


def service_token(**overrides) -> str:
    return _sign({"sub": "service-account", "aud": ["sanigest-analytics-service"], "azp": "sanigest-gateway-service",
                  "scope": "basic sanigest.analytics.delegated", **overrides})


def foreign_token() -> str:
    """Firmado con otra clave: la firma no valida."""
    return _sign({"sub": "x", "aud": ["sanigest-api"]}, key=_OTHER_KEY)
