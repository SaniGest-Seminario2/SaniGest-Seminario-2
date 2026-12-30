package com.sanigest.grpc.assistant;

import com.sanigest.contract.assistant.v1.AskRequest;
import com.sanigest.contract.assistant.v1.AskResponse;
import com.sanigest.contract.assistant.v1.AssistantServiceGrpc;
import com.sanigest.contract.assistant.v1.CapabilitiesResponse;
import com.sanigest.contract.assistant.v1.GetCapabilitiesRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the assistant gRPC contract (assistant-service). The channel belongs to the caller; each call
 * carries the configured deadline, the user's {@code authorization} header and the correlation identifier. It does
 * not retry: a repeated question would consume the user's limit and the AI API again.
 */
public class AssistantServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public AssistantServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getCapabilities(GetCapabilitiesRequest request, String authorization,
            StreamObserver<CapabilitiesResponse> observer) {
        stub(authorization).getCapabilities(request, observer);
    }

    public void ask(AskRequest request, String authorization, StreamObserver<AskResponse> observer) {
        stub(authorization).ask(request, observer);
    }

    private AssistantServiceGrpc.AssistantServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(AssistantServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
