# Shared authorization

`com.sanigest:authorization` answers who operates and what they can do in a company, for the services that ask User Service and Company Service. Add the dependency `com.sanigest:authorization:0.1.0-SNAPSHOT` and declare the `UserServiceClient` and `CompanyServiceClient` beans: the library registers `CurrentUserResolver` and `CompanyPermissionClient`.

- Both are remote calls: call them before opening a transaction.
- Any error or ambiguous answer is a denial. Permissions are never cached.
- The identity is cached for `sanigest.current-user-cache.ttl` (60s by default, 10m at most): that is how long a suspension takes to have effect.

Company Service does not use it: it evaluates its own permissions, and its `CurrentUserResolver` also compares the email of the token.
