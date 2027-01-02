import pytest

from app.assistant.guards.limits import LimitExceeded, QuestionLimiter


def test_limits_per_minute_and_day_are_per_user():
    now = [0.0]
    limiter = QuestionLimiter(2, 3, clock=lambda: now[0])
    limiter.check_limits("a")
    limiter.check_limits("a")
    with pytest.raises(LimitExceeded, match="assistantTooFast"):
        limiter.check_limits("a")
    limiter.check_limits("b")
    now[0] = 61
    limiter.check_limits("a")
    now[0] = 200
    with pytest.raises(LimitExceeded, match="assistantDailyLimit"):
        limiter.check_limits("a")
    now[0] = 86_401
    limiter.check_limits("a")
