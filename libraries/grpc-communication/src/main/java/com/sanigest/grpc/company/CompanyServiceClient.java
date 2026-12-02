package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.grpc.GrpcClient;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.time.Duration;

/** Cliente reutilizable del contrato gRPC de empresas. El canal pertenece al llamador. */
public class CompanyServiceClient {
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final GrpcClient client;
    private final Duration timeout;

    public CompanyServiceClient(GrpcClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    public void createCompany(CreateCompanyRequest request, String authorization, StreamObserver<CompanyResponse> observer) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, authorization);
        GrpcClient.withTimeout(CompanyServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata))
            .createCompany(request, observer);
    }
}
