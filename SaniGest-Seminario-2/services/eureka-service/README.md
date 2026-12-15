# Eureka Service

Registro de servicios Eureka independiente, configurado para funcionar sin otros nodos ni servidor de configuración.

```sh
mvn -f services/eureka-service/pom.xml test
docker compose up --build -d eureka-service
```

El panel está disponible en http://localhost:8761 y el registro en `http://localhost:8761/eureka/`. Para cambiar el puerto publicado, define `EUREKA_PORT` antes de ejecutar Compose. Los contenedores de una misma red Docker pueden usar `http://eureka-service:8761/eureka/` como URL del registro.

Este servicio no registra automáticamente los demás servicios; cada cliente debe configurarse por separado. Eureka conserva su configuración local y puede arrancar independientemente de Config Server.
