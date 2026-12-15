# Manejo compartido de errores

La libreria `com.sanigest:errors` define categorias comunes (`ErrorCode`), `ServiceException` y conversiones para gRPC y HTTP. Agregue la dependencia al servicio y lance una excepcion clasificada cuando el mensaje sea seguro para el cliente:

```java
throw new ServiceException(ErrorCode.NOT_FOUND, "Company not found");
```

En el limite gRPC utilice `ErrorMapper.toGrpc(error)`. En el gateway, `ErrorMapper.toHttp(status)` proporciona el codigo HTTP, mensaje y detalles para `ApiResponse.error`. Los errores inesperados y los errores internos no exponen sus detalles. Registre las excepciones inesperadas en el servicio que las captura. La libreria no instala manejadores globales automaticamente; cada punto de entrada debe usar el conversor apropiado.
