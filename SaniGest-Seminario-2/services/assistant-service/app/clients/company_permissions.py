"""The user's current permissions (Company Service's ``CheckPermissions``). No cache and
**fail-closed**.

They are checked on every question: a role change or a suspension applies on the next one.
"""

from collections.abc import Iterable
from dataclasses import dataclass

from app.clients.backends import BackendDenied, Backends, Caller
from app.grpc.generated import company_pb2 as pb


@dataclass(frozen=True)
class Access:
    role: str  # for metrics only: the permissions decide, the role never does
    permissions: frozenset[str]

    def allows(self, required: Iterable[str]) -> bool:
        return set(required) <= self.permissions


class CompanyPermissionClient:
    def __init__(self, backends: Backends):
        self._backends = backends

    async def access(self, caller: Caller, permissions: Iterable[str]) -> Access:
        """Raises ``BackendDenied`` if they are not an active member (no ``COMPANY_READ``, which every role has)."""
        wanted = sorted({"COMPANY_READ", *permissions})
        response = await self._backends.call(
            "check_permissions", pb.CheckPermissionsRequest(permissions=wanted), caller)
        granted = frozenset(d.permission for d in response.decisions if d.allowed and d.permission in wanted)
        if "COMPANY_READ" not in granted:
            raise BackendDenied
        return Access(pb.CompanyRole.Name(response.role).removeprefix("COMPANY_ROLE_"), granted)
