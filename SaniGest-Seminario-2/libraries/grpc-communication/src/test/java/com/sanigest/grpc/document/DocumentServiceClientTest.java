package com.sanigest.grpc.document;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.google.protobuf.ByteString;
import com.sanigest.contract.document.v1.DocumentInfo;
import com.sanigest.contract.document.v1.DocumentServiceGrpc;
import com.sanigest.contract.document.v1.RenderDocumentRequest;
import com.sanigest.contract.document.v1.RenderDocumentResponse;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class DocumentServiceClientTest {

    /** Sends "abc" in two parts, announcing the size it is told. */
    private static RenderedDocument render(long announced, Status failure) throws Exception {
        var service = new DocumentServiceGrpc.DocumentServiceImplBase() {
            @Override
            public void renderDocument(RenderDocumentRequest request, StreamObserver<RenderDocumentResponse> observer) {
                observer.onNext(RenderDocumentResponse.newBuilder().setInfo(DocumentInfo.newBuilder()
                    .setFileName("Factura 1.pdf").setContentType("application/pdf").setSize(announced)).build());
                observer.onNext(chunk("ab"));
                if (failure != null) {
                    observer.onError(failure.asRuntimeException());
                    return;
                }
                observer.onNext(chunk("c"));
                observer.onCompleted();
            }
        };
        try (var server = new GrpcServer(0, InsecureServerCredentials.create(), service.bindService()).start();
             var channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
            var result = new CompletableFuture<RenderedDocument>();
            new DocumentServiceClient(channel, Duration.ofSeconds(5)).render(RenderDocumentRequest.getDefaultInstance(),
                new StreamObserver<>() {
                    @Override public void onNext(RenderedDocument value) { result.complete(value); }
                    @Override public void onError(Throwable error) { result.completeExceptionally(error); }
                    @Override public void onCompleted() { }
                });
            return result.get(5, TimeUnit.SECONDS);
        }
    }

    private static RenderDocumentResponse chunk(String text) {
        return RenderDocumentResponse.newBuilder().setChunk(ByteString.copyFromUtf8(text)).build();
    }

    private static Status.Code failure(long announced, Status failure) {
        var error = Assertions.assertThrows(ExecutionException.class, () -> render(announced, failure));
        return assertInstanceOf(StatusRuntimeException.class, error.getCause()).getStatus().getCode();
    }

    @Test
    void joinsTheParts() throws Exception {
        var file = render(3, null);
        assertEquals("Factura 1.pdf", file.fileName());
        assertEquals("application/pdf", file.contentType());
        assertArrayEquals("abc".getBytes(), file.content());
    }

    @Test
    void neverDeliversHalfAFile() {
        assertEquals(Status.Code.INTERNAL, failure(4, null));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, failure(3, Status.DEADLINE_EXCEEDED));
    }
}
