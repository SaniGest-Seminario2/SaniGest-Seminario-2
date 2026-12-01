# HTTP response

`ApiResponse<T>` define el formato compartido `success`, `message` y `data` sin depender de Spring. Use `ApiResponse.success(message, data)` para respuestas exitosas y `ApiResponse.error(message, data)` para errores; el servicio sigue definiendo el código HTTP.

Antes de compilar un servicio localmente, instale la librería desde este directorio con `mvn install`. Para usarla en otro servicio, agregue la dependencia Maven `com.sanigest:http-response:0.1.0-SNAPSHOT` y asegúrese de instalarla también en su proceso de construcción.
