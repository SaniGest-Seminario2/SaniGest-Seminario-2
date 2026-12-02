# Comunicaci?n gRPC

Biblioteca Java para compartir canales, administrar el ciclo de vida del servidor y traducir errores. No define servicios ni contratos de negocio: se agregar?n cuando se acuerden sus operaciones y mensajes `.proto`. Requiere Java 21.

## Instalaci?n

Ejecute `mvn install` en `libraries/grpc-communication` y agregue esta dependencia al servicio (tambi?n debe instalarse durante la construcci?n de su imagen):

```xml
<dependency>
    <groupId>com.sanigest</groupId>
    <artifactId>grpc-communication</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Cada contrato debe conservarse en una ubicaci?n compartida y versionada. Configure `protoc` y `protoc-gen-grpc-java` en el m?dulo propietario del `.proto` para generar los mensajes y stubs Java; los clientes y servidores deben depender de la misma versi?n de ese m?dulo. La biblioteca incluye `grpc-protobuf` y `grpc-stub`, pero no genera contratos por s? sola.

## Uso con stubs generados

```java
// Ejemplo ilustrativo: las clases se generar?n cuando exista el contrato.
var server = new GrpcServer(50051, InsecureServerCredentials.create(), new MiServicioImpl()).start();
var client = new GrpcClient("localhost:50051", InsecureChannelCredentials.create());
var stub = GrpcClient.withTimeout(MiServicioGrpc.newBlockingStub(client.channel()), Duration.ofSeconds(10));
var respuesta = stub.consultar(solicitud);
// Al detener la aplicaci?n:
client.close();
server.close();
```

Importe `com.sanigest.grpc.*`, `io.grpc.InsecureServerCredentials`, `io.grpc.InsecureChannelCredentials` y `java.time.Duration`. En Spring, registre el cliente y el servidor como beans y cierre ambos al detener la aplicaci?n. Reutilice el canal; cree el stub con un plazo nuevo para cada llamada. El plazo tambi?n cancela el RPC en el transporte. Configure el destino y puerto desde el entorno de cada servicio.

El ejemplo usa conexiones sin cifrar solo para desarrollo local. Para despliegues protegidos proporcione credenciales TLS de gRPC al cliente y al servidor; autenticaci?n y autorizaci?n dependen de los requisitos de cada servicio.

En un manejador, capture los errores y llame `responseObserver.onError(GrpcErrors.toStatus(error))`. Los estados gRPC expl?citos se conservan, `IllegalArgumentException` se traduce a `INVALID_ARGUMENT` y los errores desconocidos a `INTERNAL` sin exponer su mensaje. Cada servicio debe registrar los errores internamente y clasificar sus excepciones de dominio con `Status` antes de convertirlas. No envuelva mensajes protobuf en `ApiResponse`: esa clase pertenece a HTTP; el gateway puede convertir la respuesta gRPC a `ApiResponse` al responder por HTTP.
