# HTTP response

`ApiResponse<T>` define el formato compartido `success`, `message`, `data` y, en los errores, `errors` sin depender de Spring. Use `ApiResponse.success(message, data)` para respuestas exitosas y `ApiResponse.error(message, data)` para errores; el servicio sigue definiendo el código HTTP.

Antes de compilar un servicio localmente, instale la librería desde este directorio con `mvn install`. Para usarla en otro servicio, agregue la dependencia Maven `com.sanigest:http-response:0.1.0-SNAPSHOT` y asegúrese de instalarla también en su proceso de construcción.

## Códigos de error

Los servicios lanzan el mensaje en español y la aplicación lo muestra en el idioma del usuario. `ApiResponse.error` busca cada mensaje en `src/main/resources/error-messages.properties` y añade su código y sus datos, además del texto de siempre en `data`:

```json
{
  "success": false,
  "message": "Error de validación",
  "data": "name: Debe tener como máximo 150 caracteres",
  "errors": [{ "field": "name", "code": "maxCharacters", "params": { "max": "150" }, "message": "Debe tener como máximo 150 caracteres" }]
}
```

Solo hace falta para los errores 400, 415 y 429: los demás no llevan detalle y la aplicación tiene su propio texto.

### Añadir o cambiar un mensaje

1. Escribir el mensaje en el servicio, como siempre.
2. Añadirlo a `error-messages.properties` con un código nuevo, sin el nombre del campo. `{max}` es un dato sin espacios; `{values*}`, uno que puede tenerlos. Si solo cambia la redacción, se cambia el texto y **no** el código.
3. Añadir el mismo código a `src/shared/i18n/es/server.ts` y `en/server.ts` del frontend.

Si falta el paso 2 falla `ErrorSourcesTest`, que lee el código de los servicios; si falta el 3, `serverErrors.test.ts` del frontend. De un mensaje sin código la aplicación no muestra el texto: pone uno general en el idioma del usuario.
