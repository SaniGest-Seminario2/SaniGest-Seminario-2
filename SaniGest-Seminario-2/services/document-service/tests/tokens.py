"""Test JWT issuer (RS256) and a fake JWKS: same claims that Keycloak sets."""

import time
import uuid
from dataclasses import dataclass

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa

from app.config.settings import Settings

ISSUER = "http://localhost:8080/realms/sanigest"
SETTINGS = Settings(KEYCLOAK_ISSUER_URI=ISSUER)

_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
_OTHER_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


@dataclass
class _SigningKey:
    key: object


class FakeJwks:
    """Replaces ``jwt.PyJWKClient``: it always returns the test issuer's public key."""

    def get_signing_key_from_jwt(self, token: str) -> _SigningKey:
        return _SigningKey(_KEY.public_key())


def service_token(key=_KEY, **overrides) -> str:
    now = int(time.time())
    claims = {"iss": ISSUER, "iat": now, "exp": now + 300, "jti": str(uuid.uuid4()), "typ": "Bearer",
              "sub": "service-account", "aud": ["sanigest-document-service"], "azp": "sanigest-gateway-service",
              "scope": "basic sanigest.document.internal", **overrides}
    return jwt.encode(claims, key, algorithm="RS256", headers={"kid": "test"})


def user_token() -> str:
    return service_token(sub="6f1c2d3e-0000-4000-8000-000000000001", aud=["sanigest-api"], azp="sanigest-local",
                         scope="openid")


def foreign_token() -> str:
    """Signed with another key: the signature does not validate."""
    return service_token(key=_OTHER_KEY)
