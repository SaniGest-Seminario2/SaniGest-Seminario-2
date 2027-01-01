import time

import pytest

from app.security.tokens import CallerNotAllowed, ServiceTokenValidator, TokenError, extract_bearer_token
from tests.tokens import SETTINGS, FakeJwks, foreign_token, service_token, user_token

validator = ServiceTokenValidator(SETTINGS, jwks_client=FakeJwks())


def test_a_known_service_is_accepted():
    assert validator.validate_token(service_token()) == "sanigest-gateway-service"


@pytest.mark.parametrize("token, error", [
    (user_token(), TokenError),
    (foreign_token(), TokenError),
    (service_token(aud=["sanigest-billing-service"]), TokenError),
    (service_token(iss="http://otro/realms/sanigest"), TokenError),
    (service_token(exp=int(time.time()) - 120), TokenError),
    (service_token(typ="ID"), TokenError),
    (service_token(azp=""), TokenError),
    ("no-es-un-jwt", TokenError),
    (service_token(scope="basic"), CallerNotAllowed),
    (service_token(azp="sanigest-user-service"), CallerNotAllowed),
])
def test_anything_else_is_rejected(token, error):
    with pytest.raises(error):
        validator.validate_token(token)


@pytest.mark.parametrize("header, expected", [
    ("Bearer abc", "abc"), ("Bearer   ", None), ("Basic abc", None), (None, None), ("", None),
])
def test_bearer(header, expected):
    assert extract_bearer_token(header) == expected
