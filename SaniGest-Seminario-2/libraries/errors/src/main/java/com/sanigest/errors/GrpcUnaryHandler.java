package com.sanigest.errors;

import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * Plantilla de las llamadas unarias gRPC de todos los servicios, para que las reglas de error se apliquen en
 * un solo lugar:
 * <ul>
 *   <li>{@link ServiceException} conserva su código y su mensaje (apto para el cliente).</li>
 *   <li>Cualquier otra excepción se responde como {@code INTERNAL} enmascarado. En el log de error va solo su
 *       tipo: el mensaje de una excepción de persistencia puede contener datos personales. El stack, en DEBUG.</li>
 *   <li>La respuesta se emite fuera del {@code try}: un fallo al serializarla no se confunde con un error del
 *       caso de uso ni provoca un segundo {@code onError}.</li>
 *   <li>Los logs llevan solo la operación, el código y la duración; nunca la solicitud ni su {@code toString()}.</li>
 * </ul>
 */
public final class GrpcUnaryHandler {

    private GrpcUnaryHandler() {}

    /**
     * Ganchos opcionales para métricas o logs con IDs de la respuesta. Se invocan antes de emitirla; no deben
     * lanzar excepciones.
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
            log.info("{} rechazada: code={}, durationMs={}", operation, e.getCode(), elapsed.toMillis());
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        } catch (Exception e) {
            Duration elapsed = elapsed(started);
            listener.failed(ErrorCode.INTERNAL, elapsed);
            log.error("Error inesperado en {}: type={}, durationMs={}", operation, e.getClass().getName(),
                elapsed.toMillis());
            log.debug("Detalle del error inesperado en {}", operation, e);
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        }
        Duration elapsed = elapsed(started);
        listener.succeeded(response, elapsed);
        log.info("{} completada: durationMs={}", operation, elapsed.toMillis());
        observer.onNext(response);
        observer.onCompleted();
    }

    private static Duration elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started);
    }
}
