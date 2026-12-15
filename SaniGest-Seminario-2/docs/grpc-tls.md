# gRPC con TLS / mTLS (OBS-SEC-001)

## Estado

| Aspecto | Estado |
|---|---|
| TLS de servidor, TLS de cliente con verificación de CA y hostname, mTLS (`clientAuth=REQUIRE`) | Implementado y probado (`GrpcTransportCredentialsTest`, certificados efímeros) |
| Arranque rechazado con `PLAINTEXT` bajo el perfil `prod`/`production` | Implementado y probado |
| Despliegue con TLS en `compose.yml` | **No desplegado**: la red local de Docker usa `PLAINTEXT` por defecto |

Que el soporte exista en el código no hace al sistema apto para producción: hace falta una PKI, la distribución de los
secretos y activarlo en cada entorno.

## Configuración

Una propiedad por servicio, compartida por su servidor gRPC y sus canales de salida (`sanigest.grpc.tls`, variables
`GRPC_TLS_*`):

| Modo | Servidor | Cliente |
|---|---|---|
| `PLAINTEXT` | Sin cifrado. Solo desarrollo local. | Sin cifrado |
| `TLS` | Presenta `certificate-chain` + `private-key` | Verifica el servidor contra `trust-certificates` (CA) y el hostname del target |
| `MUTUAL_TLS` | Como TLS y además exige un certificado de cliente firmado por `trust-certificates` | Como TLS y presenta su propio `certificate-chain` + `private-key` |

- La verificación de cadena y hostname es la de grpc-java: no hay `TrustManager` propio, trust-all ni opción para
  desactivarla. El certificado del servidor debe llevar en el SAN el nombre del target (`company-service`,
  `user-service`).
- En `MUTUAL_TLS` el mismo certificado actúa como servidor y como cliente: debe tener EKU `serverAuth` y `clientAuth`.
- Los errores de configuración (fichero ilegible, falta de clave) detienen el arranque e indican la propiedad, no la ruta.
- mTLS autentica el **canal**. No sustituye al token de servicio ni al JWT de usuario
  ([service-to-service-auth.md](service-to-service-auth.md)), que siguen siendo la base de la autorización.

## Secretos y rotación

- Las claves privadas nunca van al repositorio. Los tests generan una CA y certificados efímeros en un directorio
  temporal (`EphemeralPki`, con `keytool`).
- Se montan como ficheros de solo lectura (Docker/Kubernetes secrets) y se referencian con `GRPC_TLS_CERTIFICATE_CHAIN`,
  `GRPC_TLS_PRIVATE_KEY` y `GRPC_TLS_TRUST_CERTIFICATES`.
- Los ficheros se leen al arrancar. Para rotar:
  1. Añadir la CA nueva al bundle `trust-certificates` de todos los servicios y reiniciarlos.
  2. Emitir los certificados nuevos y reiniciar cada servicio.
  3. Retirar la CA antigua del bundle y reiniciar.

  No hay recarga en caliente.
- Vigencia recomendada: certificados de servicio cortos (≤ 90 días) con renovación automatizada fuera del servicio.

## Activarlo en local

```bash
# Generar una PKI de prueba FUERA del repositorio y montarla en los tres servicios gRPC.
GRPC_TLS_MODE=MUTUAL_TLS
GRPC_TLS_CERTIFICATE_CHAIN=/run/secrets/grpc/tls.crt
GRPC_TLS_PRIVATE_KEY=/run/secrets/grpc/tls.key
GRPC_TLS_TRUST_CERTIFICATES=/run/secrets/grpc/ca.crt
```

`compose.yml` ya pasa estas variables a gateway, company-service y user-service. Montar los ficheros requiere añadir un
volumen de secretos en un `compose.override.yml` local (no versionado).
