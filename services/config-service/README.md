# Config Service

Spring Cloud Config Server centraliza la configuración de los clientes. Por defecto usa el perfil `native` y lee los archivos de `config-data/` desde el sistema de archivos. Compose monta esa carpeta en `/config-data` como solo lectura:

```sh
docker compose up --build -d config-service eureka-service gateway-service
```

Comprueba la configuración del gateway en `http://localhost:8081/gateway-service/default`. El puerto publicado se puede cambiar con `CONFIG_PORT`. Los cambios en los archivos locales están disponibles en la siguiente consulta; los clientes normalmente deben reiniciarse para aplicarlos.

Para ejecutarlo fuera de Docker, usa Java 21 y Maven. Define `CONFIG_DATA_LOCATION` como una URL `file:` absoluta que apunte a la carpeta `config-data` del repositorio, incluyendo la barra final, y ejecuta `mvn -f services/config-service/pom.xml spring-boot:run`. El puerto de escucha se cambia con `PORT`.

Para leer de Git en lugar de archivos locales, activa el perfil `git`: en Compose define `CONFIG_PROFILE=git`; fuera de Docker define `SPRING_PROFILES_ACTIVE=git`. La URL y la rama se pueden cambiar mediante `CONFIG_GIT_URI` y `CONFIG_GIT_LABEL`; por defecto se usa el repositorio de SaniGest y la rama `main`, con `config-data` como subdirectorio. Los cambios deben estar publicados en esa rama para que el servidor los lea.

El gateway falla al arrancar si Config Server no está disponible. Compose reinicia el contenedor hasta que pueda conectarse. Eureka mantiene su configuración local para poder arrancar independientemente. El servidor no tiene autenticación: Compose lo publica solo en localhost; configura protección y acceso privado antes de usarlo en un entorno compartido y no guardes secretos en el repositorio.