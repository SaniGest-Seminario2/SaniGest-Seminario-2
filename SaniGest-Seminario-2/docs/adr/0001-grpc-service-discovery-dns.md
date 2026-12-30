# ADR 0001 — gRPC service discovery through DNS, not Eureka (OBS-ARCH-001)

- Status: accepted
- Date: 2026-12-15

## Context

The services register with Eureka (`eureka-service`), but the gRPC channels use a fixed target
(`COMPANY_GRPC_TARGET=company-service:50051`, `USER_GRPC_TARGET=user-service:50052`) resolved by Docker's DNS. No
code uses `DiscoveryClient` or a `NameResolver` for Eureka. Observation OBS-ARCH-001 points out that inconsistency.

## Decision

gRPC services are discovered through **DNS** (the Docker Compose service name today, a Kubernetes Service
later). Eureka is not introduced into gRPC. Eureka stays as the registry and dashboard of the HTTP services until
the platform replaces it; it is not part of the critical path of the gRPC calls.

## Reasons

- **Hostname verification.** TLS/mTLS (docs/grpc-tls.md) checks the SAN against the target's name. With DNS that name
  is stable (`company-service`). With Eureka, IPs or instance hostnames would be resolved, and the certificates would have to
  cover them.
- **Startup dependencies.** Eureka would add a dependency at startup and on every resolution. With DNS, an Eureka outage
  does not affect the calls.
- **Load balancing.** It comes from grpc-java's DNS resolver (`round_robin` if configured) or from the platform's
  Service. A custom `NameResolver` for Eureka would be code to maintain with no benefit.
- **Project instruction.** Do not introduce Eureka into gRPC just to close the observation.

## Consequences

- `*_GRPC_TARGET` must be a DNS name that resolves inside the environment's network; the server's certificate includes it in
  the SAN.
- Scaling a gRPC service horizontally requires a DNS with several records (Compose `deploy.replicas`, a headless
  Service in Kubernetes) and the `round_robin` policy on the channel.
- If Eureka is removed in the future, the gRPC calls do not change.
