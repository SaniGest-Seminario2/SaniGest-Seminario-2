package com.sanigest.grpc.document;

import com.sanigest.contract.document.v1.DocumentInfo;
import com.sanigest.contract.document.v1.DocumentServiceGrpc;
import com.sanigest.contract.document.v1.RenderDocumentRequest;
import com.sanigest.contract.document.v1.RenderDocumentResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of document-service: data in, PDF or Excel out. The channel belongs to the caller and carries its
 * service credential. The user does not travel: <b>the caller has already checked their permission</b> and sends only
 * what they may see.
 */
public class DocumentServiceClient {

    private final GrpcClient client;
    private final Duration timeout;

    public DocumentServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** The observer receives the whole file, once, or the error: never half a file. */
    public void render(RenderDocumentRequest request, StreamObserver<RenderedDocument> observer) {
        GrpcClient.withTimeout(DocumentServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(CorrelationId.clientInterceptor())
            .renderDocument(request, new Joiner(observer));
    }

    private static final class Joiner implements StreamObserver<RenderDocumentResponse> {

        private final StreamObserver<RenderedDocument> target;
        private final ByteArrayOutputStream content = new ByteArrayOutputStream();
        private DocumentInfo info;

        Joiner(StreamObserver<RenderedDocument> target) {
            this.target = target;
        }

        @Override
        public void onNext(RenderDocumentResponse part) {
            if (part.hasInfo()) info = part.getInfo();
            else content.writeBytes(part.getChunk().toByteArray());
        }

        @Override
        public void onError(Throwable error) {
            target.onError(error);
        }

        @Override
        public void onCompleted() {
            if (info == null || info.getSize() != content.size()) {
                target.onError(Status.INTERNAL.withDescription("Incomplete document").asRuntimeException());
                return;
            }
            target.onNext(new RenderedDocument(info.getFileName(), info.getContentType(), content.toByteArray()));
            target.onCompleted();
        }
    }
}
