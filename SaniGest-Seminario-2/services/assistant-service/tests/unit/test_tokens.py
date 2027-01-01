import time

import pytest

from app.security.tokens import CallerNotAllowed, TokenError, TokenValidator, extract_bearer_token
from tests.tokens import SETTINGS, FakeJwks, foreign_token, service_token, user_token

validator = TokenValidator(SETTINGS, jwks_client=FakeJwks())


def test_valid_user_and_service_tokens():
    assert validator.validate_user(user_token()).subject.startswith("6f1c2d3e")
    assert validator.validate_service(service_token()).client_id == "sanigest-gateway-service"


@pytest.mark.parametrize("token", [
    user_token(aud=["account"]),                     # without the public audience
    user_token(typ="ID"),                            # ID token
    user_token(sub=""),                              # no subject
    user_token(iss="http://otro/realms/sanigest"),   # another issuer
    user_token(exp=int(time.time()) - 120),          # expired (beyond the margin)
    foreign_token(),                                 # signature from another key
    service_token(),                                 # a service token is not a user one
    "no-es-un-jwt",
])
def test_invalid_user_tokens(token):
    with pytest.raises(TokenError):
        validator.validate_user(token)


def test_a_user_token_cannot_be_used_as_service_credentials():
    with pytest.raises(TokenError):
        validator.validate_service(user_token())


@pytest.mark.parametrize("token, error", [
    (service_token(scope="basic"), CallerNotAllowed),
    (service_token(azp="sanigest-billing-service"), CallerNotAllowed),
    (service_token(azp=""), TokenError),
    (service_token(aud=["sanigest-billing-service"]), TokenError),
])
def test_service_token_rules(token, error):
    with pytest.raises(error):
        validator.validate_service(token)


@pytest.mark.parametrize("header, expected", [
    ("Bearer abc", "abc"), ("Bearer   ", None), ("Basic abc", None), (None, None), ("", None),
])
def test_bearer(header, expected):
    assert extract_bearer_token(header) == expected
