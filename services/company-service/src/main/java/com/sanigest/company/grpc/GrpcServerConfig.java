package com.sanigest.company.grpc;

import com.sanigest.grpc.GrpcServer;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerInterceptors;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GrpcServerConfig {
    @Bean(destroyMethod = "close")
    GrpcServer grpcServer(@Value("${company.grpc.port:50051}") int port, CompanyGrpcService service, GrpcAuthenticationInterceptor auth) throws IOException {
        GrpcServer server = new GrpcServer(port, InsecureServerCredentials.create(), ServerInterceptors.intercept(service, auth));
        try {
            server.start();
            return server;
        } catch (IOException | RuntimeException | Error e) {
            server.close();
            throw e;
        }
    }
}
