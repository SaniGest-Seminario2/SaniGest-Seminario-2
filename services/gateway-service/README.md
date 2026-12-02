# Gateway Service

Punto de entrada reactivo basado en Spring Cloud Gateway. Se registra en Eureka y usa Spring Cloud LoadBalancer para resolver las rutas `lb://` que se configuren para los servicios de SaniGest.

```sh
mvn -f services/gateway-service/pom.xml test
docker compose up --build -d config-service eureka-service gateway-service
```

El gateway escucha en `http://localhost:8082`; su estado está disponible en `/actuator/health`. El puerto publicado en Compose se puede cambiar con `GATEWAY_PORT`. Fuera de Docker, `PORT` cambia el puerto de escucha y `EUREKA_URL` la dirección del registro (por defecto `http://localhost:8761/eureka/`). Dentro de Compose se utiliza el nombre de servicio de Docker para conectar con Eureka.

El gateway requiere Config Server al arrancar y carga su configuración desde `config-data/gateway-service.yml`. `CONFIG_SERVER_URL` cambia la dirección del servidor (por defecto `http://localhost:8081`). Consulta `services/config-service/README.md` para configurar el origen de los datos.

El descubrimiento automático de rutas permanece desactivado para no publicar todos los servicios registrados sin revisión. Las nuevas rutas deben definir explícitamente su política de seguridad.

## Empresas por gRPC

`POST /companies` recibe el mismo JSON documentado en `services/company-service/README.md` y reenv?a el token `Authorization: Bearer <token>` a company-service mediante gRPC. El servicio valida el JWT y utiliza su `sub` como propietario. El gateway responde con `ApiResponse`; errores de autenticaci?n, validaci?n, indisponibilidad y plazo se traducen a HTTP.

Configure `COMPANY_GRPC_TARGET` (por defecto `localhost:50051`; Compose usa `company-service:50051`) y `COMPANY_GRPC_TIMEOUT` (por defecto `10s`). La direcci?n se resuelve directamente y no mediante Eureka. El enlace gRPC usa texto plano, apropiado ?nicamente para una red de desarrollo confiable; use TLS antes de transmitir tokens en una red no confiable.

Para ejecuci?n local instale con `mvn install` las bibliotecas `http-response`, `grpc-communication` y `company-contract`, y despu?s compile el gateway. En Compose las im?genes instalan estas dependencias autom?ticamente.
