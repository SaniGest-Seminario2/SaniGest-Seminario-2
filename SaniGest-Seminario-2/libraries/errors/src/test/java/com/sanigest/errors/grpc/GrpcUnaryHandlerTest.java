package com.sanigest.errors.grpc;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class GrpcUnaryHandlerTest {

    private static final Logger log = LoggerFactory.getLogger(GrpcUnaryHandlerTest.class);

    @Test
    void emitsResponseAndCompletes() {
        var observer = new RecordingObserver<String>();
        var listener = new RecordingListener<String>();
        GrpcUnaryHandler.unary(log, "Op", observer, () -> "ok", listener);

        assertEquals(List.of("ok"), observer.values);
        assertTrue(observer.completed);
        assertNull(observer.error);
        assertEquals("ok", listener.succeeded);
    }

    @Test
    void serviceExceptionKeepsCodeAndMessage() {
        var observer = new RecordingObserver<String>();
        var listener = new RecordingListener<String>();
        GrpcUnaryHandler.unary(log, "Op", observer, () -> { throw CommonErrors.emailNotVerified(); }, listener);

        var status = Status.fromThrowable(observer.error);
        assertEquals(Status.Code.PERMISSION_DENIED, status.getCode());
        assertEquals(CommonErrors.EMAIL_NOT_VERIFIED, status.getDescription());
        assertEquals(ErrorCode.PERMISSION_DENIED, listener.failed);
        assertTrue(observer.values.isEmpty());
        assertFalse(observer.completed);
    }

    @Test
    void unexpectedExceptionIsMaskedAsInternal() {
        var observer = new RecordingObserver<String>();
        var listener = new RecordingListener<String>();
        GrpcUnaryHandler.unary(log, "Op", observer,
            () -> { throw new IllegalStateException("duplicate key email=x@y.com"); }, listener);

        var status = Status.fromThrowable(observer.error);
        assertEquals(Status.Code.INTERNAL, status.getCode());
        assertEquals(CommonErrors.INTERNAL_ERROR, status.getDescription());
        assertEquals(ErrorCode.INTERNAL, listener.failed);
    }

    private static final class RecordingObserver<T> implements StreamObserver<T> {
        final List<T> values = new ArrayList<>();
        Throwable error;
        boolean completed;

        @Override public void onNext(T value) { values.add(value); }
        @Override public void onError(Throwable throwable) { error = throwable; }
        @Override public void onCompleted() { completed = true; }
    }

    private static final class RecordingListener<T> implements GrpcUnaryHandler.Listener<T> {
        T succeeded;
        ErrorCode failed;

        @Override public void recordSuccess(T response, Duration elapsed) { succeeded = response; }
        @Override public void recordFailure(ErrorCode code, Duration elapsed) { failed = code; }
    }
}
