package com.sanigest.gateway.grpc;

import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.gateway.config.CorrelationIdWebFilter;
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
 * Adaptador común de una llamada gRPC unaria a una respuesta REST, con las reglas del Gateway:
 * <ul>
 *   <li>Convierte el {@link StreamObserver} en {@code Mono.create} y cancela la llamada gRPC si el cliente HTTP se
 *       desconecta o cancela (la operación remota pudo haberse confirmado ya: no se reintenta).</li>
 *   <li>Propaga el identificador de correlación de la solicitud HTTP como metadata gRPC.</li>
 *   <li>Traduce los errores con {@link ErrorMapper#toHttp(Status)} al formato {@link ApiResponse}; cualquier error que
 *       no sea un estado gRPC se trata como INTERNAL (enmascarado).</li>
 *   <li>Registra solo operación, códigos y duración: nunca cuerpos, correos, tokens ni el header Authorization.</li>
 * </ul>
 */
public final class GatewayGrpcCalls {

    private static final Logger log = LoggerFactory.getLogger(GatewayGrpcCalls.class);

    private GatewayGrpcCalls() {}

    /**
     * @param operation nombre del RPC para el log (constante, baja cardinalidad)
     * @param call      invoca el método asíncrono del cliente con el observer recibido
     * @param success   estado HTTP de éxito
     * @param message   mensaje de éxito para el cliente
     * @param mapper    convierte la respuesta gRPC al cuerpo REST; puede lanzar StatusRuntimeException INTERNAL si la
     *                  respuesta trae un valor desconocido (contratos desalineados)
     */
    public static <T> Mono<ResponseEntity<ApiResponse<?>>> unary(String operation, Consumer<StreamObserver<T>> call,
            HttpStatus success, String message, Function<T, ?> mapper) {
        return call(operation, call, response -> ResponseEntity.status(success)
            .body(ApiResponse.success(message, mapper.apply(response))));
    }

    /**
     * Como {@link #unary}, con dos lecturas: la segunda usa la respuesta de la primera y el cuerpo reúne las dos. Si
     * cualquiera falla, la respuesta es su error: nunca un cuerpo a medias.
     */
    public static <A, B> Mono<ResponseEntity<ApiResponse<?>>> unary(String operation, Consumer<StreamObserver<A>> first,
            BiConsumer<A, StreamObserver<B>> second, String message, BiFunction<A, B, ?> mapper) {
        Mono<Object> body = fetch(first).flatMap(a -> GatewayGrpcCalls.<B>fetch(observer -> second.accept(a, observer))
            .map(b -> mapper.apply(a, b)));
        return respond(operation, body, value -> ResponseEntity.ok(ApiResponse.success(message, value)));
    }

    /**
     * Como {@link #unary}, cuando el éxito es un archivo y no un {@link ApiResponse}; los errores sí lo son. Siempre se
     * descarga: el navegador no lo interpreta como página ni lo guarda en caché.
     */
    public static <T> Mono<ResponseEntity<?>> file(String operation, Consumer<StreamObserver<T>> call,
            Function<T, FileBody> mapper) {
        return call(operation, call, response -> {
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
        return respond(operation, fetch(call), mapper);
    }

    private static <T> Mono<T> fetch(Consumer<StreamObserver<T>> call) {
        return Mono.deferContextual(view -> {
                String correlation = view.getOrDefault(CorrelationIdWebFilter.CONTEXT_KEY, null);
                return Mono.<T>create(sink -> {
                    // ROOT y no current(): una llamada encadenada a la respuesta de otra corre en el contexto de esa
                    // otra, que se cancela al terminar.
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
                                sink.error(Status.INTERNAL.withDescription("Respuesta gRPC vacía").asRuntimeException());
                            } else {
                                sink.success(result);
                            }
                        }
                    }));
                });
            });
    }

    @SuppressWarnings("unchecked") // R es ResponseEntity<ApiResponse<?>> o ResponseEntity<?>: ambos admiten un error.
    private static <T, R extends ResponseEntity<?>> Mono<R> respond(String operation, Mono<T> source,
            Function<T, R> mapper) {
        long started = System.nanoTime();
        return source.map(mapper)
            .doOnNext(r -> log.info("{}: status={}, durationMs={}", operation, r.getStatusCode().value(),
                elapsedMillis(started)))
            .onErrorResume(error -> {
                Status status = error instanceof StatusRuntimeException e ? e.getStatus() : Status.INTERNAL;
                var mapped = ErrorMapper.toHttp(status);
                log.info("{}: status={}, grpc={}, durationMs={}", operation, mapped.status(), status.getCode(),
                    elapsedMillis(started));
                return Mono.just((R) error(mapped.status(), mapped.message(), mapped.details()));
            });
    }

    public static ResponseEntity<ApiResponse<?>> error(int status, String message, Object details) {
        return ResponseEntity.status(status).body(ApiResponse.error(message, details));
    }

    public static ResponseEntity<ApiResponse<?>> unauthenticated() {
        return error(HttpStatus.UNAUTHORIZED.value(), CommonErrors.AUTHENTICATION_REQUIRED, null);
    }

    public static ResponseEntity<ApiResponse<?>> validation(String details) {
        return error(HttpStatus.BAD_REQUEST.value(), "Error de validación", details);
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
