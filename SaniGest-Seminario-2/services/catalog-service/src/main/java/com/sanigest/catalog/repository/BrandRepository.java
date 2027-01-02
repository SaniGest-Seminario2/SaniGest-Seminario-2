package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.command.SaveBrandCommand;
import com.sanigest.catalog.dtos.view.ProductBrand;
import com.sanigest.catalog.utils.specification.ProductSpecifications;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Brands of a company's products. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class BrandRepository {

    private static final String SELECT = "SELECT id, company_id, name, active, version FROM product_brands ";

    private final JdbcClient jdbc;

    public BrandRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** By name, with the inactive ones last. */
    public List<ProductBrand> list(long companyId) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId ORDER BY active DESC, " + ProductSpecifications.foldedSql("name"))
            .param("companyId", companyId).query(BrandRepository::map).list();
    }

    /** Those whose name contains the text, ignoring case and accents. */
    public List<UUID> findMatching(long companyId, String text) {
        return jdbc.sql("SELECT id FROM product_brands WHERE company_id = :companyId AND " + ProductSpecifications.foldedSql("name")
                + " LIKE :text")
            .param("companyId", companyId)
            .param("text", "%" + ProductSpecifications.escape(TextNormalizer.fold(text)) + "%").query(UUID.class).list();
    }

    public Optional<ProductBrand> find(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId AND id = :id")
            .param("companyId", companyId).param("id", id).query(BrandRepository::map).optional();
    }

    /** It cannot change until the end of the transaction. Several can use it at once. */
    public Optional<ProductBrand> findForShare(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId AND id = :id FOR SHARE")
            .param("companyId", companyId).param("id", id).query(BrandRepository::map).optional();
    }

    public void insert(UUID id, SaveBrandCommand values) {
        jdbc.sql("INSERT INTO product_brands (id, company_id, name) VALUES (:id, :companyId, :name)")
            .param("id", id).param("companyId", values.companyId()).param("name", values.name()).update();
    }

    /** @return whether it still had that version */
    public boolean update(UUID id, SaveBrandCommand values, long expectedVersion) {
        return jdbc.sql("""
                UPDATE product_brands SET name = :name, active = :active, version = version + 1
                WHERE id = :id AND company_id = :companyId AND version = :version
                """)
            .param("id", id).param("companyId", values.companyId()).param("name", values.name())
            .param("active", values.active()).param("version", expectedVersion).update() == 1;
    }

    private static ProductBrand map(ResultSet resultSet, int row) throws SQLException {
        return new ProductBrand(resultSet.getObject("id", UUID.class), resultSet.getLong("company_id"),
            resultSet.getString("name"), resultSet.getBoolean("active"), resultSet.getLong("version"));
    }
}
