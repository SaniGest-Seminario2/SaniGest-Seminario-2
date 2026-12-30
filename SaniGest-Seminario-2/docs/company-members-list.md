# Member list with name and email

`GET /companies/{companyId}/members?page=0&size=20&status=ACTIVE&role=CASHIER&q=ana`

Screen: `/team/members` (users tab). Permission: `MEMBERS_READ` (every role in the company has it; see
[company-rbac.md](company-rbac.md)).

## Response

`ApiResponse.success("Miembros obtenidos", PageBody<MembershipBody>)`. Each element:

| Field | Source | Note |
|---|---|---|
| `firstName`, `lastName`, `email` | user-service | `null` if user-service did not respond or the user does not exist |
| `role` | company-service | `OWNER`, `ADMIN`, … |
| `status` | company-service | `ACTIVE`, `SUSPENDED`, `INACTIVE` (without `status`: ACTIVE and SUSPENDED) |
| `joinedAt` | company-service | UTC instant (ISO-8601) when the membership was created; the frontend shows it in `America/Santo_Domingo` |
| `membershipId`, `userId`, `companyId`, `updatedAt` | company-service | |

`q` (optional, max. 100 characters) searches, case-insensitively, in "first name last name" and in the email. The
wildcards `%` and `_` are searched literally. Order: join date, ascending.

## Flow

Name and email live in user-service, roles in company-service. To avoid copying personal data between services,
company-service requests them over gRPC (`UserService/GetUserProfiles`) on each listing, **outside** any transaction
(`CompanyManagementFacade`):

- **Without `q`**: page of memberships (authorizes `MEMBERS_READ`) → profiles of those IDs. If user-service is not
  available (UNAVAILABLE / DEADLINE_EXCEEDED), the page is returned without profiles: role and status are still useful.
- **With `q`**: candidate IDs by status and role (authorizes) → user-service filters by text → page restricted to the
  matches (authorizes again). Here a user-service failure is propagated (503/504): without it, filtering is not possible.
  Limit: 2,000 candidates (400 if exceeded; filter by status or role).

## Security

- `GetUserProfiles` only accepts IDs (1–500 per call) and never searches the whole users table. user-service does not
  know the companies: it trusts that the caller authorized beforehand, which is why the `service-auth` matrix only allows it to
  `sanigest-company-service` ([service-to-service-auth.md](service-to-service-auth.md)); the gateway does not expose it.
- The messages and records with a name or an email are marked as `SENSITIVE` and their `toString()` only shows IDs.
- No cache: the name and the email must be seen up to date.
