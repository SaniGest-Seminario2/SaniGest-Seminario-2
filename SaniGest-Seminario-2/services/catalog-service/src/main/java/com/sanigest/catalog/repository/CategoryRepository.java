package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.type.CategoryKind;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A company's categories. Those of {@link SystemCategory} are never deleted. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class CategoryRepository {

    private static final String SELECT = """
        SELECT id, company_id, system_code, name, parent_id, kind, active, version FROM product_categories
        """;

    private final JdbcClient jdbc;

    public CategoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds the system's if the company has none yet. Two simultaneous calls add them once. */
    public void ensureSystemCategories(long companyId) {
        boolean exist = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_categories WHERE company_id = :companyId)")
            .param("companyId", companyId).query(Boolean.class).single();
        if (exist) return;
        for (var category : SystemCategory.values()) {
            jdbc.sql("""
                    INSERT INTO product_categories (id, company_id, system_code, kind) VALUES (:id, :companyId, :code, :kind)
                    ON CONFLICT DO NOTHING
                    """)
                .param("id", category.idFor(companyId)).param("companyId", companyId).param("code", category.name())
                .param("kind", category.kind().name()).update();
        }
    }

    public List<ProductCategory> list(long companyId) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId ORDER BY id").param("companyId", companyId)
            .query(CategoryRepository::map).list();
    }

    /** Locks all of the company's: the rules of one depend on the others. */
    public List<ProductCategory> lockAll(long companyId) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId ORDER BY id FOR UPDATE").param("companyId", companyId)
            .query(CategoryRepository::map).list();
    }

    public Optional<ProductCategory> find(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId AND id = :id")
            .param("companyId", companyId).param("id", id).query(CategoryRepository::map).optional();
    }

    /** It cannot change until the end of the transaction. Several can use it at once. */
    public Optional<ProductCategory> findForShare(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId AND id = :id FOR SHARE")
            .param("companyId", companyId).param("id", id).query(CategoryRepository::map).optional();
    }

    /** Whether it has any product or service that {@code kind} does not accept. */
    public boolean hasItemsOutside(long companyId, UUID id, CategoryKind kind) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM products WHERE company_id = :companyId AND category_id = :id
                                                        AND :kind <> 'BOTH' AND type <> :kind)
                """)
            .param("companyId", companyId).param("id", id).param("kind", kind.name()).query(Boolean.class).single();
    }

    public void insert(UUID id, SaveCategoryCommand values) {
        jdbc.sql("""
                INSERT INTO product_categories (id, company_id, name, parent_id, kind) VALUES (:id, :companyId, :name, :parentId, :kind)
                """)
            .param("id", id).param("companyId", values.companyId()).param("name", values.name())
            .param("parentId", values.parentId(), Types.OTHER).param("kind", values.kind().name()).update();
    }

    public void update(UUID id, SaveCategoryCommand values) {
        jdbc.sql("""
                UPDATE product_categories SET name = :name, parent_id = :parentId, kind = :kind, active = :active, version = version + 1
                WHERE id = :id AND company_id = :companyId
                """)
            .param("id", id).param("companyId", values.companyId()).param("name", values.name(), Types.VARCHAR)
            .param("parentId", values.parentId(), Types.OTHER).param("kind", values.kind().name())
            .param("active", values.active()).update();
    }

    public void deactivateChildren(long companyId, UUID parentId) {
        jdbc.sql("""
                UPDATE product_categories SET active = FALSE, version = version + 1
                WHERE company_id = :companyId AND parent_id = :parentId AND active
                """)
            .param("companyId", companyId).param("parentId", parentId).update();
    }

    private static ProductCategory map(ResultSet resultSet, int row) throws SQLException {
        String systemCode = resultSet.getString("system_code");
        return new ProductCategory(resultSet.getObject("id", UUID.class), resultSet.getLong("company_id"),
            systemCode == null ? null : SystemCategory.valueOf(systemCode), resultSet.getString("name"),
            resultSet.getObject("parent_id", UUID.class), CategoryKind.valueOf(resultSet.getString("kind")),
            resultSet.getBoolean("active"), resultSet.getLong("version"));
    }
}
