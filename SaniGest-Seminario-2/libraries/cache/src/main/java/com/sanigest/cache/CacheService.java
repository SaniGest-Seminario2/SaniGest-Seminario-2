package com.sanigest.cache;

import java.time.Duration;
import java.util.Optional;

/**
 * Caché distribuida de solo optimización: ningún dato de negocio vive únicamente aquí.
 * <p>
 * Las lecturas y escrituras fallan "abiertas": si Redis no responde dentro del timeout, {@link #get} devuelve vacío
 * y {@link #put} no hace nada, y el llamador consulta la fuente real. Así una caída de Redis degrada la latencia,
 * nunca la disponibilidad.
 * <p>
 * {@link #evict} es distinto: devuelve si la invalidación se confirmó, porque una invalidación perdida en silencio
 * deja datos viejos (por ejemplo, un permiso revocado que sigue valiendo). El TTL acota ese riesgo en el peor caso.
 * <p>
 * Las claves no deben contener datos personales (correos, tokens): usar IDs o {@link CacheKeys#hash}.
 */
public interface CacheService {

    <T> Optional<T> get(String key, Class<T> type);

    /** El TTL es obligatorio: no hay entradas sin expiración. */
    void put(String key, Object value, Duration ttl);

    /** @return {@code true} si Redis confirmó el borrado (exista o no la clave); {@code false} si falló */
    boolean evict(String key);

    boolean exists(String key);
}
