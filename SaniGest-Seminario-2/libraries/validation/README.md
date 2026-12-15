# Validaciones compartidas

`com.sanigest:validation` agrupa errores de Jakarta Bean Validation y convierte valores de enums, sin depender de HTTP, gRPC ni Spring. Agrega la dependencia `com.sanigest:validation:0.1.0-SNAPSHOT` y configura un proveedor de Bean Validation en cada servicio (por ejemplo, `spring-boot-starter-validation`).

```java
var errors = new ValidationErrors();
var tipo = errors.parseEnum(Tipo.class, entrada, "tipo");
errors.validate(validator, solicitud);
if (errors.hasErrors()) {
    throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
}
```

Los errores se ordenan por campo y se devuelve un mensaje por campo; los campos obligatorios tienen prioridad sobre los errores de formato. Para un enum inválido se muestran los valores permitidos; para exigirlo usa `@NotNull` en el DTO. Se pueden omitir campos concretos de la validación pasando sus nombres a `validate`. Las reglas y mensajes de cada campo siguen declarándose en el DTO de cada servicio.

`@ValidEmail` valida el formato del correo y exige un dominio con punto; `@ValidCurrency` valida códigos ISO 4217 reconocidos por Java. Para exigirlos, combina estas anotaciones con `@NotBlank`. No verifican la existencia del buzón ni si la moneda está vigente en un país.
