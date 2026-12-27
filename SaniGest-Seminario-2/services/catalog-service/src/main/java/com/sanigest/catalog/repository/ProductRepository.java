package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.entity.Product;

import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link ProductSpecifications}, que siempre lo incluye.
 */
public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    /** Misma expresión que el índice único {@code uk_products_company_sku}. */
    @Query("SELECT COUNT(p) > 0 FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) = LOWER(:sku)")
    boolean existsBySku(@Param("companyId") long companyId, @Param("sku") String sku);

    /** Otro artículo de la empresa con ese SKU: conservar el propio no es un duplicado. */
    @Query("SELECT COUNT(p) > 0 FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) = LOWER(:sku) "
        + "AND p.id <> :id")
    boolean existsBySkuInAnother(@Param("companyId") long companyId, @Param("sku") String sku, @Param("id") UUID id);

    /** @param skus en minúsculas, como los devuelve */
    @Query("SELECT LOWER(p.sku) FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) IN :skus")
    Set<String> findExistingSkus(@Param("companyId") long companyId, @Param("skus") Collection<String> skus);

    /** @param names en minúsculas, como los devuelve */
    @Query("SELECT LOWER(p.name) FROM Product p WHERE p.companyId = :companyId AND LOWER(p.name) IN :names")
    Set<String> findExistingNames(@Param("companyId") long companyId, @Param("names") Collection<String> names);

    /** Hasta el final de la transacción: dos importaciones con la misma clave se ejecutan una detrás de otra. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    Optional<Product> findByCompanyIdAndId(long companyId, UUID id);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Product> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /** Productos de cualquier empresa sin evento de costo en el outbox. Solo para la carga inicial. */
    @Query(nativeQuery = true, value = """
        SELECT p.* FROM products p
        WHERE p.type = 'PRODUCT'
          AND NOT EXISTS (SELECT 1 FROM outbox_events e
                          WHERE e.aggregate_type = :aggregateType AND e.aggregate_id = CAST(p.id AS text))
        ORDER BY p.created_at, p.id
        LIMIT :limit""")
    List<Product> findWithoutCostEvent(@Param("aggregateType") String aggregateType, @Param("limit") int limit);

    /** Indicadores en una sola consulta. Sin mínimo se compara con 0; lo que no controla existencias no cuenta. */
    @Query("""
        SELECT new com.sanigest.catalog.dtos.ProductSummary(
            COUNT(p),
            COUNT(CASE WHEN p.type = com.sanigest.catalog.enums.ProductType.PRODUCT THEN 1 END),
            COUNT(CASE WHEN p.type = com.sanigest.catalog.enums.ProductType.SERVICE THEN 1 END),
            COUNT(CASE WHEN p.currentStock <= COALESCE(p.minStock, 0) THEN 1 END))
        FROM Product p WHERE p.companyId = :companyId
        """)
    ProductSummary summarize(@Param("companyId") long companyId);
}
