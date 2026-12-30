package com.sanigest.errors;

import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * Template for the unary gRPC calls of all the services, so that the error rules are applied in one place:
 * <ul>
 *   <li>{@link ServiceException} keeps its code and its message (suitable for the client).</li>
 *   <li>Any other exception is answered as a masked {@code INTERNAL}. Only its type goes in the error
 *       log: a persistence exception's message may contain personal data. The stack, at DEBUG.</li>
 *   <li>The response is emitted outside the {@code try}: a failure to serialize it is not mistaken for a use
 *       case error and does not cause a second {@code onError}.</li>
 *   <li>The logs carry only the operation, the code and the duration; never the request or its
 *   {@code toString()}.</li>
 * </ul>
 */
public final class GrpcUnaryHandler {

    private GrpcUnaryHandler() {}

    /**
     * Optional hooks for metrics or logs with IDs from the response. They are called before emitting it; they
     * must not throw exceptions.
     */
    public interface Listener<T> {
        default void succeeded(T response, Duration elapsed) {}
        default void failed(ErrorCode code, Duration elapsed) {}
    }

    public static <T> void unary(Logger log, String operation, StreamObserver<T> observer, Supplier<T> call) {
        unary(log, operation, observer, call, new Listener<>() {});
    }

    public static <T> void unary(Logger log, String operation, StreamObserver<T> observer, Supplier<T> call,
            Listener<T> listener) {
        long started = System.nanoTime();
        T response;
        try {
            response = call.get();
        } catch (ServiceException e) {
            Duration elapsed = elapsed(started);
            listener.failed(e.getCode(), elapsed);
            log.info("{} rejected: code={}, durationMs={}", operation, e.getCode(), elapsed.toMillis());
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        } catch (Exception e) {
            Duration elapsed = elapsed(started);
            listener.failed(ErrorCode.INTERNAL, elapsed);
            log.error("Unexpected error in {}: type={}, durationMs={}", operation, e.getClass().getName(),
                elapsed.toMillis());
            log.debug("Details of the unexpected error in {}", operation, e);
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        }
        Duration elapsed = elapsed(started);
        listener.succeeded(response, elapsed);
        log.info("{} completed: durationMs={}", operation, elapsed.toMillis());
        observer.onNext(response);
        observer.onCompleted();
    }

    private static Duration elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started);
    }
}
