# Gateway Service

Reactive entry point based on Spring Cloud Gateway. It registers with Eureka and uses Spring Cloud LoadBalancer to resolve the `lb://` routes configured for the SaniGest services.

```sh
mvn -f services/gateway-service/pom.xml test
docker compose up --build -d config-service eureka-service gateway-service
```

The gateway listens on `http://localhost:8082`; its status is available at `/actuator/health`. The port published in Compose can be changed with `GATEWAY_PORT`. Outside Docker, `PORT` changes the listening port and `EUREKA_URL` the registry address (`http://localhost:8761/eureka/` by default). Inside Compose, the Docker service name is used to connect to Eureka.

The gateway requires Config Server at startup and loads its configuration from `config-data/gateway-service.yml`. `CONFIG_SERVER_URL` changes the server's address (`http://localhost:8081` by default). See `services/config-service/README.md` to configure the source of the data.

Automatic route discovery stays disabled so that not every registered service is published without review. New routes must define their security policy explicitly.

## Companies over gRPC

`POST /companies` receives the same JSON documented in `services/company-service/README.md` and forwards the `Authorization: Bearer <token>` token to company-service over gRPC. The service validates the JWT and uses its `sub` as the owner. The gateway answers with `ApiResponse`; authentication, validation, unavailability and deadline errors are translated to HTTP.

Configure `COMPANY_GRPC_TARGET` (`localhost:50051` by default; Compose uses `company-service:50051`) and `COMPANY_GRPC_TIMEOUT` (`10s` by default). The address is resolved directly and not through Eureka. The gRPC link uses plaintext, suitable only for a trusted development network; use TLS before sending tokens over an untrusted network.

To run it locally, install the `http-response`, `grpc-communication` and `company-contract` libraries with `mvn install`, and then compile the gateway. In Compose the images install these dependencies automatically.
