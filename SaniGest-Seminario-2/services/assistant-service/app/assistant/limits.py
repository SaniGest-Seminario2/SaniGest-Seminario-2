"""Question limit per user: each one costs money. In memory, per instance; it resets with the service."""

import time
from collections import defaultdict, deque

MINUTE, DAY = 60.0, 86_400.0


class LimitExceeded(Exception):
    """The message is suitable for the user."""


class QuestionLimiter:
    def __init__(self, per_minute: int, per_day: int, clock=time.monotonic):
        self._per_minute = per_minute
        self._per_day = per_day
        self._clock = clock
        self._asked: dict[str, deque[float]] = defaultdict(deque)

    def check(self, user: str) -> None:
        """Counts the question or raises ``LimitExceeded`` without counting it."""
        now = self._clock()
        asked = self._asked[user]
        while asked and now - asked[0] >= DAY:
            asked.popleft()
        if len(asked) >= self._per_day:
            raise LimitExceeded("Llegaste al límite de preguntas de hoy. Inténtalo mañana.")
        if sum(1 for t in asked if now - t < MINUTE) >= self._per_minute:
            raise LimitExceeded("Has hecho muchas preguntas seguidas. Espera un minuto e inténtalo de nuevo.")
        asked.append(now)
