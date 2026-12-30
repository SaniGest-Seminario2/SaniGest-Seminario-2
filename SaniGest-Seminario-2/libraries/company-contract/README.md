# Company gRPC contract

The file `src/main/proto/company.proto` defines the shared messages and service. Maven generates the Java classes and the stubs during `generate-sources`; they are not edited by hand.

To work from the full repository, import the root `pom.xml` into the IDE as a Maven project. From the root you can generate the contract and compile company-service and its libraries with:

```sh
mvn -pl services/company-service -am test
```

For the gateway use `mvn -pl services/gateway-service -am test`. The root project lets Maven resolve the local modules in order. If the IDE was already open, update the Maven projects; in VS Code run **Java: Clean Java Language Server Workspace** if the old diagnostics persist and import the project again. Generation requires Java 21 and access to the protoc and gRPC Maven artifacts.

If a single service is compiled with `mvn -f services/company-service/pom.xml`, first install its libraries in the same local Maven repository the IDE uses. If `-Dmaven.repo.local` is used, configure that same location in the IDE; a different cache does not share the installed artifacts.

The IDE does not run protoc. After changing a `.proto`, or if the IDE does not find the generated classes, run `mvn -pl libraries/company-contract,libraries/user-contract install -DskipTests` and then **Java: Rebuild Projects**.
