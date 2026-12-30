# Config Service

Spring Cloud Config Server centralizes the clients' configuration. By default it uses the `native` profile and reads the files in `config-data/` from the file system. Compose mounts that folder at `/config-data` as read-only:

```sh
docker compose up --build -d config-service eureka-service gateway-service
```

Check the gateway's configuration at `http://localhost:8081/gateway-service/default`. The published port can be changed with `CONFIG_PORT`. Changes to the local files are available on the next query; clients normally have to be restarted to apply them.

To run it outside Docker, use Java 21 and Maven. Define `CONFIG_DATA_LOCATION` as an absolute `file:` URL that points to the repository's `config-data` folder, including the trailing slash, and run `mvn -f services/config-service/pom.xml spring-boot:run`. The listening port is changed with `PORT`.

To read from Git instead of local files, activate the `git` profile: in Compose define `CONFIG_PROFILE=git`; outside Docker define `SPRING_PROFILES_ACTIVE=git`. The URL and the branch can be changed with `CONFIG_GIT_URI` and `CONFIG_GIT_LABEL`; by default it uses the SaniGest repository and the `main` branch, with `config-data` as the subdirectory. Changes must be pushed to that branch for the server to read them.

The gateway fails to start if Config Server is not available. Compose restarts the container until it can connect. Eureka keeps its configuration local so that it can start independently. The server has no authentication: Compose publishes it only on localhost; set up protection and private access before using it in a shared environment, and do not store secrets in the repository.
