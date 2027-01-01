package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A company's warehouses. Exactly one is the default: that of whatever does not say which one. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class WarehouseRepository {

    private static final String DEFAULT_CODE = "ALM-01";
    private static final String SELECT = """
        SELECT id, company_id, code, name, address, active, is_default, version FROM warehouses
        """;

    private final JdbcClient jdbc;

    public WarehouseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** It creates it if the company does not have one yet. Two simultaneous calls get the same one. */
    public UUID defaultOf(long companyId) {
        return findDefault(companyId).orElseGet(() -> {
            jdbc.sql("""
                    INSERT INTO warehouses (id, company_id, code, is_default) VALUES (:id, :companyId, :code, TRUE)
                    ON CONFLICT DO NOTHING
                    """)
                .param("id", UUID.randomUUID()).param("companyId", companyId).param("code", DEFAULT_CODE).update();
            return findDefault(companyId).orElseThrow();
        });
    }

    private Optional<UUID> findDefault(long companyId) {
        return jdbc.sql("SELECT id FROM warehouses WHERE company_id = :companyId AND is_default")
            .param("companyId", companyId).query(UUID.class).optional();
    }

    public boolean exists(long companyId, UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM warehouses WHERE company_id = :companyId AND id = :id)")
            .param("companyId", companyId).param("id", id).query(Boolean.class).single();
    }

    /** It cannot be deactivated until the end of the transaction. Several can use it at once. */
    public Optional<Warehouse> findForShare(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId AND id = :id FOR SHARE")
            .param("companyId", companyId).param("id", id).query(WarehouseRepository::map).optional();
    }

    /** Locks all of the company's: changing the default one touches two. */
    public List<Warehouse> lockAll(long companyId) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId ORDER BY id FOR UPDATE")
            .param("companyId", companyId).query(WarehouseRepository::map).list();
    }

    /** The default one first and the inactive ones last. */
    public List<Warehouse> list(long companyId) {
        return jdbc.sql(SELECT + "WHERE company_id = :companyId ORDER BY is_default DESC, active DESC, lower(code)")
            .param("companyId", companyId).query(WarehouseRepository::map).list();
    }

    /** With units, with reservations that have not expired, or with a transfer on the way. */
    public boolean inUse(UUID id, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_levels WHERE warehouse_id = :id AND on_hand <> 0)
                    OR EXISTS (SELECT 1 FROM stock_reservations WHERE warehouse_id = :id AND expires_at > :now)
                    OR EXISTS (SELECT 1 FROM stock_transfers WHERE status = 'IN_TRANSIT' AND :id IN (from_warehouse_id, to_warehouse_id))
                """)
            .param("id", id).param("now", now).query(Boolean.class).single();
    }

    public void insert(UUID id, SaveWarehouseCommand values) {
        jdbc.sql("""
                INSERT INTO warehouses (id, company_id, code, name, address) VALUES (:id, :companyId, :code, :name, :address)
                """)
            .param("id", id).param("companyId", values.companyId()).param("code", values.code())
            .param("name", values.name(), java.sql.Types.VARCHAR)
            .param("address", values.address(), java.sql.Types.VARCHAR).update();
    }

    public void update(UUID id, SaveWarehouseCommand values) {
        jdbc.sql("""
                UPDATE warehouses SET code = :code, name = :name, address = :address, active = :active,
                                      is_default = :isDefault, version = version + 1
                WHERE id = :id AND company_id = :companyId
                """)
            .param("id", id).param("companyId", values.companyId()).param("code", values.code())
            .param("name", values.name(), java.sql.Types.VARCHAR)
            .param("address", values.address(), java.sql.Types.VARCHAR)
            .param("active", values.active()).param("isDefault", values.isDefault()).update();
    }

    /** Call it before making another one the default. */
    public void clearDefault(long companyId) {
        jdbc.sql("UPDATE warehouses SET is_default = FALSE, version = version + 1 WHERE company_id = :companyId AND is_default")
            .param("companyId", companyId).update();
    }

    private static Warehouse map(ResultSet resultSet, int row) throws SQLException {
        return new Warehouse(resultSet.getObject("id", UUID.class), resultSet.getLong("company_id"),
            resultSet.getString("code"),
            resultSet.getString("name"), resultSet.getString("address"), resultSet.getBoolean("active"),
            resultSet.getBoolean("is_default"),
            resultSet.getLong("version"));
    }
}
