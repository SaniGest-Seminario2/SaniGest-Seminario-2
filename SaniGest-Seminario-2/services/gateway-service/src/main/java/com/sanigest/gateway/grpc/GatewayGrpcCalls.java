package com.sanigest.gateway.grpc;

import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.http.response.ApiResponse;

import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import reactor.core.publisher.Mono;

/**
 * Common adapter from a unary gRPC call to a REST response, with the Gateway's rules:
 * <ul>
 *   <li>It converts the {@link StreamObserver} into {@code Mono.create} and cancels the gRPC call if the HTTP client
 *       disconnects or cancels (the remote operation may have already committed: it is not retried).</li>
 *   <li>It propagates the HTTP request's correlation identifier as gRPC metadata.</li>
 *   <li>It translates the errors with {@link ErrorMapper#toHttp(Status)} to the {@link ApiResponse} format; any error
 *   that
 *       is not a gRPC status is treated as INTERNAL (masked).</li>
 *   <li>It only logs operation, codes and duration: never bodies, emails, tokens or the Authorization header.</li>
 * </ul>
 */
public final class GatewayGrpcCalls {

    private static final Logger log = LoggerFactory.getLogger(GatewayGrpcCalls.class);

    private GatewayGrpcCalls() {}

    /**
     * @param operation name of the RPC for the log (constant, low cardinality)
     * @param call      invokes the client's asynchronous method with the received observer
     * @param success   HTTP success status
     * @param message   success message for the client
     * @param mapper converts the gRPC response to the REST body; it may throw StatusRuntimeException INTERNAL if the
     *                  response carries an unknown value (misaligned contracts)
     */
    public static <T> Mono<ResponseEntity<ApiResponse<?>>> unary(String operation, Consumer<StreamObserver<T>> call,
            HttpStatus success, String message, Function<T, ?> mapper) {
        return call(operation, call, response -> ResponseEntity.status(success)
            .body(ApiResponse.success(message, mapper.apply(response))));
    }

    /**
     * Like {@link #unary}, with two reads: the second one uses the first one's response and the body gathers both.
     * If either fails, the response is its error: never a half-built body.
     */
    public static <A, B> Mono<ResponseEntity<ApiResponse<?>>> unary(String operation, Consumer<StreamObserver<A>> first,
            BiConsumer<A, StreamObserver<B>> second, String message, BiFunction<A, B, ?> mapper) {
        Mono<Object> body = fetchResponse(first)
            .flatMap(firstResponse -> GatewayGrpcCalls.<B>fetchResponse(observer -> second.accept(firstResponse,
                observer))
            .map(secondResponse -> mapper.apply(firstResponse, secondResponse)));
        return respond(operation, body, value -> ResponseEntity.ok(ApiResponse.success(message, value)));
    }

    /**
     * Like {@link #unary}, when success is a file and not an {@link ApiResponse}; the errors are. It is always
     * downloaded: the browser neither interprets it as a page nor caches it.
     */
    public static <T> Mono<ResponseEntity<?>> fileResponse(String operation, Consumer<StreamObserver<T>> call,
            Function<T, FileBody> mapper) {
        return fileResponse(operation, fetchResponse(call), mapper);
    }

    /** Like the previous one, when the file needs several calls: they are chained with {@link #fetch}. */
    public static <T> Mono<ResponseEntity<?>> fileResponse(String operation, Mono<T> source,
        Function<T, FileBody> mapper) {
        return respond(operation, source, response -> {
            var file = mapper.apply(response);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore()).body(file.content());
        });
    }

    public record FileBody(String name, String contentType, byte[] content) {}

    private static <T, R extends ResponseEntity<?>> Mono<R> call(String operation, Consumer<StreamObserver<T>> call,
            Function<T, R> mapper) {
        return respond(operation, fetchResponse(call), mapper);
    }

    /** A unary call, to chain it with others; its error is the gRPC status. */
    public static <T> Mono<T> fetchResponse(Consumer<StreamObserver<T>> call) {
        return Mono.deferContextual(view -> {
                String correlation = view.getOrDefault(CorrelationIdWebFilter.CONTEXT_KEY, null);
                return Mono.<T>create(sink -> {
                    // ROOT and not current(): a call chained to another one's response runs in that other one's
                    // context, which is canceled when it ends.
                    Context base = Context.ROOT;
                    if (CorrelationId.isValid(correlation)) {
                        base = base.withValue(CorrelationId.CONTEXT_KEY, correlation);
                    }
                    Context.CancellableContext context = base.withCancellation();
                    sink.onDispose(() -> context.cancel(null));
                    context.run(() -> call.accept(new StreamObserver<>() {
                        private T result;

                        @Override public void onNext(T response) { result = response; }

                        @Override public void onError(Throwable error) { sink.error(error); }

                        @Override public void onCompleted() {
                            if (result == null) {
                                sink.error(Status.INTERNAL.withDescription("Empty gRPC response").asRuntimeException());
                            } else {
                                sink.success(result);
                            }
                        }
                    }));
                });
            });
    }

    @SuppressWarnings("unchecked") // R is ResponseEntity<ApiResponse<?>> or ResponseEntity<?>: both accept an error.
    private static <T, R extends ResponseEntity<?>> Mono<R> respond(String operation, Mono<T> source,
            Function<T, R> mapper) {
        long started = System.nanoTime();
        return source.map(mapper)
            .doOnNext(reply -> log.info("{}: status={}, durationMs={}", operation, reply.getStatusCode().value(),
                elapsedMillis(started)))
            .onErrorResume(error -> {
                Status status = error instanceof StatusRuntimeException exception ? exception.getStatus()
                    : Status.INTERNAL;
                var mapped = ErrorMapper.toHttp(status);
                log.info("{}: status={}, grpc={}, durationMs={}", operation, mapped.status(), status.getCode(),
                    elapsedMillis(started));
                return Mono.just((R) errorResponse(mapped.status(), mapped.message(), mapped.details()));
            });
    }

    public static ResponseEntity<ApiResponse<?>> errorResponse(int status, String message, Object details) {
        return ResponseEntity.status(status).body(ApiResponse.error(message, details));
    }

    public static ResponseEntity<ApiResponse<?>> unauthenticatedResponse() {
        return errorResponse(HttpStatus.UNAUTHORIZED.value(), CommonErrors.AUTHENTICATION_REQUIRED, null);
    }

    public static ResponseEntity<ApiResponse<?>> validationResponse(String details) {
        return errorResponse(HttpStatus.BAD_REQUEST.value(), "Validation error", details);
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
