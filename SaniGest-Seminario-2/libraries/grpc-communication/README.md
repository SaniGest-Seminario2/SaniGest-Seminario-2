# Comunicación gRPC

Esta biblioteca contiene utilidades para canales, servidores y errores gRPC, además de clientes reutilizables como `com.sanigest.grpc.company.CompanyServiceClient`. El contrato y los mensajes de empresas están en `libraries/company-contract`, que genera los stubs Java a partir de `company.proto`.

El cliente recibe un `GrpcClient` y un plazo; `createCompany` acepta el mensaje generado, el encabezado de autorización y un `StreamObserver`. El servicio que lo utiliza administra el canal y su cierre. La implementación que recibe la llamada y aplica la lógica de negocio permanece en company-service.

Desde la raíz, Maven resuelve los módulos en orden con `mvn -pl services/gateway-service -am test`. Para instalar bibliotecas por separado, instale primero `libraries/company-contract` y después `libraries/grpc-communication`. Se requiere Java 21.

Las conexiones actuales usan texto plano para desarrollo. Para redes no confiables, configure TLS en ambos extremos.
