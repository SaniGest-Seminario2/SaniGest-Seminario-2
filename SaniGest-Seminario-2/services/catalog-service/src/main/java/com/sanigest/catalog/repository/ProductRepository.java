package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.dtos.summary.VariantCount;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.utils.specification.ProductSpecifications;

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
 * Every query takes {@code companyId}: authorizing does not replace the company filter. Searches with
 * {@link JpaSpecificationExecutor} start from {@link ProductSpecifications}, which always includes it.
 */
public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    /** Same expression as the unique index {@code uk_products_company_sku}. */
    @Query("SELECT COUNT(p) > 0 FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) = LOWER(:sku)")
    boolean existsBySku(@Param("companyId") long companyId, @Param("sku") String sku);

    /** Another item of the company with that SKU: keeping its own is not a duplicate. */
    @Query("SELECT COUNT(p) > 0 FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) = LOWER(:sku) "
        + "AND p.id <> :id")
    boolean existsBySkuInAnother(@Param("companyId") long companyId, @Param("sku") String sku, @Param("id") UUID id);

    /** @param skus in lowercase, as it returns them */
    @Query("SELECT LOWER(p.sku) FROM Product p WHERE p.companyId = :companyId AND LOWER(p.sku) IN :skus")
    Set<String> findExistingSkus(@Param("companyId") long companyId, @Param("skus") Collection<String> skus);

    /**
     * Of some barcodes, those that an item has, its own or that of one of its units.
     *
     * @param barcodes in lowercase, as it returns them
     * @param except   item whose barcodes do not count; {@code null}: all count
     */
    @Query(nativeQuery = true, value = """
        SELECT lower(p.barcode) FROM products p
        WHERE p.company_id = :companyId AND lower(p.barcode) IN (:barcodes) AND p.id IS DISTINCT FROM CAST(:except AS uuid)
        UNION
        SELECT lower(u.barcode) FROM product_units u
        WHERE u.company_id = :companyId AND lower(u.barcode) IN (:barcodes) AND u.product_id IS DISTINCT FROM CAST(:except AS uuid)""")
    Set<String> findTakenBarcodes(@Param("companyId") long companyId, @Param("barcodes") Collection<String> barcodes,
        @Param("except") UUID except);

    /** @param names in lowercase, as it returns them */
    @Query("SELECT LOWER(p.name) FROM Product p WHERE p.companyId = :companyId AND LOWER(p.name) IN :names")
    Set<String> findExistingNames(@Param("companyId") long companyId, @Param("names") Collection<String> names);

    /** Until the end of the transaction: two imports with the same key run one after the other. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    Optional<Product> findByCompanyIdAndId(long companyId, UUID id);

    /** {@code FOR UPDATE}: two simultaneous edits are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Product> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    @Query("SELECT p.name FROM Product p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<String> findName(@Param("companyId") long companyId, @Param("id") UUID id);

    /** In the order in which they were created. */
    @Query("SELECT p FROM Product p WHERE p.companyId = :companyId AND p.parentId = :parentId ORDER BY p.createdAt, p.sku")
    List<Product> findVariants(@Param("companyId") long companyId, @Param("parentId") UUID parentId);

    /** How many variants each parent has; one without any does not come. */
    @Query("SELECT new com.sanigest.catalog.dtos.summary.VariantCount(p.parentId, COUNT(p)) FROM Product p "
        + "WHERE p.companyId = :companyId AND p.parentId IN :parentIds GROUP BY p.parentId")
    List<VariantCount> countVariants(@Param("companyId") long companyId, @Param("parentIds") Collection<UUID> parentIds);

    /** Products of any company without a cost event in the outbox. Only for the initial load. */
    @Query(nativeQuery = true, value = """
        SELECT p.* FROM products p
        WHERE p.type = 'PRODUCT'
          AND NOT EXISTS (SELECT 1 FROM outbox_events e
                          WHERE e.aggregate_type = :aggregateType AND e.aggregate_id = CAST(p.id AS text))
        ORDER BY p.created_at, p.id
        LIMIT :limit""")
    List<Product> findWithoutCostEvent(@Param("aggregateType") String aggregateType, @Param("limit") int limit);

    /**
     * Indicators in a single query. Without a minimum it compares with 0; what does not track stock does not count, nor does a parent,
     * which stands for its variants.
     */
    @Query("""
        SELECT new com.sanigest.catalog.dtos.summary.ProductSummary(
            COUNT(p),
            COUNT(CASE WHEN p.type = com.sanigest.catalog.enums.type.ProductType.PRODUCT THEN 1 END),
            COUNT(CASE WHEN p.type = com.sanigest.catalog.enums.type.ProductType.SERVICE THEN 1 END),
            COUNT(CASE WHEN p.currentStock <= COALESCE(p.minStock, 0) THEN 1 END))
        FROM Product p WHERE p.companyId = :companyId AND (p.parentId IS NOT NULL OR p.attributes IS NULL)
        """)
    ProductSummary summarize(@Param("companyId") long companyId);
}
