# Company service

Servicio para registrar empresas del usuario autenticado. Requiere Java 21, PostgreSQL, Config Server, Eureka y un token de acceso JWT emitido por el realm `sanigest` de Keycloak.

La configuración se encuentra en `config-data/company-service.yml`. Para ejecución local, cree la base `sanigest_company` y el usuario correspondiente, y configure `COMPANY_DB_PASSWORD`. Opcionalmente configure `COMPANY_DB_URL`, `COMPANY_DB_USERNAME`, `CONFIG_SERVER_URL`, `EUREKA_URL`, `KEYCLOAK_ISSUER_URI` y `KEYCLOAK_JWK_SET_URI`. El issuer debe coincidir exactamente con el campo `iss` de los tokens; la URL de claves debe ser accesible desde el servicio. `COMPANY_DDL_AUTO` usa `update` por defecto para desarrollo; en producción se deben gestionar migraciones y configurar un valor apropiado.

Con Docker Compose, agregue `COMPANY_DB_PASSWORD` al archivo `.env` y ejecute `docker compose up --build`. Compose crea una base PostgreSQL independiente con almacenamiento persistente sin publicar los puertos de company-service en el host. El issuer debe coincidir con el `iss` del token; las claves públicas se consultan por separado mediante `KEYCLOAK_JWK_SET_URI` en la red interna de Compose. Si cambia el puerto o la URL pública de Keycloak, ajuste `KEYCLOAK_ISSUER_URI` para que coincida con los tokens emitidos.

Para ejecutarlo localmente, instale primero las librerías compartidas con `mvn install`, en este orden: `libraries/http-response` y `libraries/security`. Después ejecute `mvn spring-boot:run` en este directorio. El endpoint requiere `Authorization: Bearer <token>`:

* `POST /companies`: crea una empresa y toma el dueño del `sub` del token.

Una creación exitosa responde con HTTP 201 y el formato `{"success":true,"message":"Empresa creada","data":{...}}`.

Ejemplo de cuerpo para crear:

```json
{
  "name": "Mi empresa",
  "legalName": "Mi empresa SRL",
  "taxId": "401007551",
  "companyType": "PERSONA_JURIDICA",
  "economicActivity": "SERVICIOS",
  "email": "contacto@ejemplo.com",
  "province": "Santo Domingo",
  "municipality": "Santo Domingo Este",
  "currency": "DOP",
  "address": "Calle principal 1"
}
```

Los campos `legalName` y `address` son opcionales. Si `legalName` no se envía o está vacío, se utiliza `name`; si se omite `address`, se guarda como texto vacío. `economicActivity` y `municipality` siguen siendo obligatorios.

El RNC (9 dígitos) o la cédula (11) se recibe con o sin guiones, se valida con su dígito verificador y se guarda solo con dígitos. `PERSONA_JURIDICA` exige RNC; `PERSONA_FISICA` acepta cédula o RNC. El correo debe tener un formato válido y un dominio con punto. La moneda debe ser un código ISO 4217 de tres letras mayúsculas reconocido por Java, por ejemplo `DOP` o `USD`. Provincia y municipio son texto: un catálogo geográfico relacionado sería preferible a enums si se necesita validar que un municipio pertenezca a una provincia.

## gRPC

El contrato compartido se encuentra en `libraries/company-contract/src/main/proto/company.proto`. El servidor inicia en `COMPANY_GRPC_PORT` (por defecto `50051`) y valida el token JWT enviado en los metadatos `authorization`; el propietario proviene exclusivamente del `sub`. El puerto gRPC solo est? disponible en la red interna de Compose. Localmente instale tambi?n `libraries/validation`, `libraries/grpc-communication` y `libraries/company-contract` con `mvn install` antes de compilar este servicio. El servicio no expone un endpoint HTTP de empresas; el frontend debe usar `http://localhost:8082/companies` a trav?s del gateway.

La configuraci?n actual usa gRPC sin TLS para desarrollo. Antes de usar una red no confiable configure credenciales TLS en ambos extremos para proteger los tokens.
