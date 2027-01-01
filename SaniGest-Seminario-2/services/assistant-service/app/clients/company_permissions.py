"""The user's current permissions (Company Service's ``CheckPermissions``). No cache and
**fail-closed**.

They are checked on every question: a role change or a suspension applies on the next one.
"""

from collections.abc import Iterable

from app.clients.backends import BackendDenied, Backends, Caller
from app.grpc.generated import company_pb2 as pb
from app.security.access import Access


class CompanyPermissionClient:
    def __init__(self, backends: Backends):
        self._backends = backends

    async def resolve_access(self, caller: Caller, permissions: Iterable[str]) -> Access:
        """Raises ``BackendDenied`` without ``ASSISTANT_USE``: every role has it, except in a company that turned the
        assistant off. Whoever is not an active member has no permissions."""
        wanted = sorted({"ASSISTANT_USE", *permissions})
        response = await self._backends.call(
            "check_permissions", pb.CheckPermissionsRequest(permissions=wanted), caller)
        granted = frozenset(
            decision.permission for decision in response.decisions if decision.allowed and decision.permission in wanted
        )
        if "ASSISTANT_USE" not in granted:
            raise BackendDenied
        return Access(pb.CompanyRole.Name(response.role).removeprefix("COMPANY_ROLE_"), granted)
