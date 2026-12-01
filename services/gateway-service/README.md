# Gateway Service

Punto de entrada reactivo basado en Spring Cloud Gateway. Se registra en Eureka y usa Spring Cloud LoadBalancer para resolver las rutas `lb://` que se configuren para los servicios de SaniGest.

```sh
mvn -f services/gateway-service/pom.xml test
docker compose up --build -d config-service eureka-service gateway-service
```

El gateway escucha en `http://localhost:8082`; su estado está disponible en `/actuator/health`. El puerto publicado en Compose se puede cambiar con `GATEWAY_PORT`. Fuera de Docker, `PORT` cambia el puerto de escucha y `EUREKA_URL` la dirección del registro (por defecto `http://localhost:8761/eureka/`). Dentro de Compose se utiliza el nombre de servicio de Docker para conectar con Eureka.

El gateway requiere Config Server al arrancar y carga su configuración desde `config-data/gateway-service.yml`. `CONFIG_SERVER_URL` cambia la dirección del servidor (por defecto `http://localhost:8081`). Consulta `services/config-service/README.md` para configurar el origen de los datos.

Todavía no hay servicios de negocio ni rutas configuradas. Al incorporarlos, define rutas explícitas con el predicado y la URI `lb://nombre-del-servicio` correspondientes en `config-data/gateway-service.yml`. El descubrimiento automático de rutas permanece desactivado para no publicar todos los servicios registrados sin revisión. El gateway no implementa autenticación; las futuras rutas deberán definir su política de seguridad antes de exponerse.
