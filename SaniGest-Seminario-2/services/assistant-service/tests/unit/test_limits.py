import pytest

from app.assistant.limits import LimitExceeded, QuestionLimiter


def test_limits_per_minute_and_day_are_per_user():
    now = [0.0]
    limiter = QuestionLimiter(2, 3, clock=lambda: now[0])
    limiter.check("a")
    limiter.check("a")
    with pytest.raises(LimitExceeded, match="assistantTooFast"):
        limiter.check("a")
    limiter.check("b")
    now[0] = 61
    limiter.check("a")
    now[0] = 200
    with pytest.raises(LimitExceeded, match="assistantDailyLimit"):
        limiter.check("a")
    now[0] = 86_401
    limiter.check("a")
