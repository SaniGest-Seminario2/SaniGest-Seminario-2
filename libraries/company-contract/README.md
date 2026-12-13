# Contrato gRPC de empresas

El archivo `src/main/proto/company.proto` define los mensajes y el servicio compartidos. Maven genera las clases Java y los stubs durante `generate-sources`; no se editan manualmente.

Para trabajar desde el repositorio completo, importe el `pom.xml` de la ra?z en el IDE como proyecto Maven. Desde la ra?z puede generar el contrato y compilar company-service y sus bibliotecas con:

```sh
mvn -pl services/company-service -am test
```

Para el gateway use `mvn -pl services/gateway-service -am test`. El proyecto ra?z permite a Maven resolver los m?dulos locales en orden. Si el IDE ya estaba abierto, actualice los proyectos Maven; en VS Code ejecute **Java: Clean Java Language Server Workspace** si persisten los diagn?sticos antiguos y vuelva a importar el proyecto. La generaci?n requiere Java 21 y acceso a los artefactos Maven de protoc y gRPC.

Si se compila un servicio aislado con `mvn -f services/company-service/pom.xml`, instale primero sus bibliotecas en el mismo repositorio local de Maven que utilice el IDE. Si se utiliza `-Dmaven.repo.local`, configure esa misma ubicaci?n en el IDE; una cach? distinta no comparte los artefactos instalados.

El IDE no ejecuta protoc. Después de cambiar un `.proto`, o si el IDE no encuentra las clases generadas, ejecute `mvn -pl libraries/company-contract,libraries/user-contract install -DskipTests` y luego **Java: Rebuild Projects**.
