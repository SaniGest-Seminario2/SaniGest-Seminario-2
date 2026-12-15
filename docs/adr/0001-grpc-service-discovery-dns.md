# ADR 0001 — Descubrimiento de servicios gRPC por DNS, no por Eureka (OBS-ARCH-001)

- Estado: aceptada
- Fecha: 2026-12-15

## Contexto

Los servicios se registran en Eureka (`eureka-service`), pero los canales gRPC usan un target fijo
(`COMPANY_GRPC_TARGET=company-service:50051`, `USER_GRPC_TARGET=user-service:50052`) resuelto por el DNS de Docker. Ningún
código usa `DiscoveryClient` ni un `NameResolver` de Eureka. La observación OBS-ARCH-001 señala esa incoherencia.

## Decisión

El descubrimiento de los servicios gRPC se hace por **DNS** (nombre de servicio de Docker Compose hoy, Service de
Kubernetes después). No se introduce Eureka en gRPC. Eureka se mantiene como registro y panel de los servicios HTTP mientras
la plataforma no lo sustituya; no forma parte de la ruta crítica de las llamadas gRPC.

## Motivos

- **Hostname verification.** TLS/mTLS (docs/grpc-tls.md) verifica el SAN contra el nombre del target. Con DNS ese nombre
  es estable (`company-service`). Con Eureka se resolverían IPs o hostnames de instancia, y los certificados tendrían que
  cubrirlos.
- **Dependencias en arranque.** Eureka añadiría una dependencia al inicio y a cada resolución. Con DNS, una caída de Eureka
  no afecta a las llamadas.
- **Balanceo.** El balanceo lo da el resolvedor DNS de grpc-java (`round_robin` si se configura) o el Service de la
  plataforma. Un `NameResolver` propio para Eureka sería código a mantener sin beneficio.
- **Instrucción del proyecto.** No introducir Eureka en gRPC solo para cerrar la observación.

## Consecuencias

- `*_GRPC_TARGET` debe ser un nombre DNS resoluble dentro de la red del entorno; el certificado del servidor lo incluye en
  el SAN.
- Escalar horizontalmente un servicio gRPC requiere un DNS con varios registros (Compose `deploy.replicas`, Service
  headless en Kubernetes) y la política `round_robin` en el canal.
- Si en el futuro se retira Eureka, las llamadas gRPC no cambian.
