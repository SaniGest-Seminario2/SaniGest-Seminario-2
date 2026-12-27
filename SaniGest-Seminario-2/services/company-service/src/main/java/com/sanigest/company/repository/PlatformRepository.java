package com.sanigest.company.repository;

import com.sanigest.company.dtos.PageQuery;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.dtos.PlatformViews.Access;
import com.sanigest.company.dtos.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.PlatformViews.Month;
import com.sanigest.company.dtos.PlatformViews.Payment;
import com.sanigest.company.enums.PlatformAction;
import com.sanigest.company.enums.PlatformSituation;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.enums.SubscriptionStatus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Consultas del panel de plataforma sobre <b>todas</b> las empresas. Solo las usa {@code PlatformPanel}. */
@Repository
public class PlatformRepository {

    /** Misma regla que {@code CompanySubscription.status}; una prueba comprueba que coinciden. */
    private static final String STATUS = """
        CASE WHEN s.suspended THEN 'SUSPENDED'
             WHEN s.complimentary THEN 'ACTIVE'
             WHEN s.period_end > :now THEN CASE WHEN s.paid THEN 'ACTIVE' ELSE 'TRIAL' END
             WHEN s.paid AND NOT s.auto_renew THEN 'CANCELED'
             WHEN s.grace_until > :now THEN
                 CASE WHEN s.paid AND s.failed_renewals = 0 THEN 'ACTIVE' ELSE 'PAST_DUE' END
             ELSE 'READ_ONLY' END""";

    private static final String TRIAL_ENDING = "(NOT s.suspended AND NOT s.complimentary AND NOT s.paid "
        + "AND s.period_end > :now AND s.period_end <= :soon)";
    private static final String RENEWAL_FAILED = "(NOT s.suspended AND s.paid AND s.auto_renew AND s.failed_renewals > 0)";
    private static final String CANCELLATION = "(NOT s.suspended AND NOT s.complimentary AND s.paid AND NOT s.auto_renew)";
    /** Misma regla que {@code CompanySubscription.getPlan}. */
    private static final String PLAN = "CASE WHEN s.complimentary THEN 'PRO' ELSE s.plan END";

    private static final String COMPANIES = " FROM companies c JOIN company_subscriptions s ON s.company_id = c.id ";

    private static final String ZONE = "America/Santo_Domingo";
    /** {@code companies.created_at} no tiene zona: es la hora local del servicio. */
    private static final String CREATED_AT = "(c.created_at AT TIME ZONE :serverZone)";

    private final JdbcClient jdbc;

    public PlatformRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<SubscriptionStatus, Integer> countByStatus(Instant now) {
        var counts = new EnumMap<SubscriptionStatus, Integer>(SubscriptionStatus.class);
        for (var status : SubscriptionStatus.values()) {
            counts.put(status, 0);
        }
        jdbc.sql("SELECT " + STATUS + " AS status, COUNT(*) AS total" + COMPANIES + "GROUP BY 1")
            .param("now", Timestamp.from(now))
            .query(rs -> {
                counts.put(SubscriptionStatus.valueOf(rs.getString("status")), rs.getInt("total"));
            });
        return counts;
    }

    /** Empresas que se volverán a cobrar solas, por el plan que se les cobrará. */
    public Map<SubscriptionPlan, Integer> renewingByPlan(Instant now) {
        var counts = new EnumMap<SubscriptionPlan, Integer>(SubscriptionPlan.class);
        jdbc.sql("SELECT s.next_plan, COUNT(*) AS total" + COMPANIES
                + "WHERE NOT s.suspended AND s.paid AND s.auto_renew AND s.grace_until > :now GROUP BY 1")
            .param("now", Timestamp.from(now))
            .query(rs -> {
                counts.put(SubscriptionPlan.valueOf(rs.getString("next_plan")), rs.getInt("total"));
            });
        return counts;
    }

    public int count(PlatformSituation situation, Instant now, Duration trialEnding) {
        return jdbc.sql("SELECT COUNT(*)" + COMPANIES + "WHERE " + condition(situation))
            .params(Map.of("now", Timestamp.from(now), "soon", Timestamp.from(now.plus(trialEnding))))
            .query(Integer.class).single();
    }

    /**
     * {@code [terminadas, pagaron]}: pruebas ya decididas (vencieron o pagaron antes) y cuántas pagaron alguna vez. Las
     * empresas sin prueba, porque ese RNC ya la usó, no cuentan; tampoco las que usan Pro sin costo.
     */
    public int[] trialOutcome(Instant now) {
        return jdbc.sql("""
                SELECT COUNT(*) FILTER (WHERE converted OR period_end <= :now), COUNT(*) FILTER (WHERE converted)
                FROM (SELECT s.period_end, EXISTS (SELECT 1 FROM subscription_payments p
                          WHERE p.company_id = s.company_id AND p.approved) AS converted
                      FROM company_subscriptions s
                      WHERE NOT s.complimentary AND EXISTS (SELECT 1 FROM subscription_trials t WHERE t.company_id = s.company_id)) x""")
            .param("now", Timestamp.from(now))
            .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).single();
    }

    /**
     * Últimos {@code months} meses, el actual incluido. Una cancelación es desactivar la renovación: cambiar el plan
     * siguiente con la renovación ya desactivada, o ampliar el plan, no cuenta como otra.
     */
    public List<Month> months(LocalDate currentMonth, int months) {
        return jdbc.sql("""
                WITH m AS (SELECT CAST(d AS date) AS month
                           FROM generate_series(CAST(:first AS timestamp), CAST(:current AS timestamp), interval '1 month') d),
                renewal AS (SELECT company_id, occurred_at, details,
                               LAG(details) OVER (PARTITION BY company_id ORDER BY occurred_at) AS previous
                            FROM audit_events
                            WHERE action = 'SUBSCRIPTION_RENEWAL_CHANGED'
                               OR (action = 'SUBSCRIPTION_ACTIVATED' AND details NOT LIKE '%upgrade=true%')),
                cancelled AS (SELECT CAST(date_trunc('month', occurred_at AT TIME ZONE :zone) AS date) AS month, COUNT(*) AS total
                              FROM renewal WHERE details LIKE 'autoRenew=false%'
                                AND (previous IS NULL OR previous NOT LIKE 'autoRenew=false%') GROUP BY 1),
                created AS (SELECT CAST(date_trunc('month', """ + CREATED_AT + """
                 AT TIME ZONE :zone) AS date) AS month, COUNT(*) AS total FROM companies c GROUP BY 1),
                paid AS (SELECT CAST(date_trunc('month', created_at AT TIME ZONE :zone) AS date) AS month, SUM(amount) AS total
                         FROM subscription_payments WHERE approved GROUP BY 1)
                SELECT m.month, COALESCE(created.total, 0) AS new_companies, COALESCE(cancelled.total, 0) AS cancellations,
                       COALESCE(paid.total, 0.00) AS collected
                FROM m LEFT JOIN created USING (month) LEFT JOIN cancelled USING (month) LEFT JOIN paid USING (month)
                ORDER BY m.month""")
            .param("first", currentMonth.minusMonths(months - 1L)).param("current", currentMonth)
            .param("zone", ZONE).param("serverZone", ZoneId.systemDefault().getId())
            .query((rs, n) -> new Month(YearMonth.from(rs.getObject("month", LocalDate.class)), rs.getInt("new_companies"),
                rs.getInt("cancellations"), rs.getBigDecimal("collected"))).list();
    }

    public PageResult<CompanyRow> companies(CompanyFilter filter, Instant now, Duration trialEnding, LocalDate month) {
        var params = new HashMap<String, Object>();
        params.put("now", Timestamp.from(now));
        var where = new StringBuilder("WHERE TRUE");
        if (!filter.text().isEmpty()) {
            // POSITION y no LIKE: un "%" escrito en la búsqueda es solo texto.
            where.append(" AND (POSITION(LOWER(:text) IN LOWER(c.name)) > 0 OR POSITION(LOWER(:text) IN LOWER(c.legal_name)) > 0");
            params.put("text", filter.text());
            if (filter.text().matches("[0-9 -]*[0-9][0-9 -]*")) {
                where.append(" OR POSITION(:digits IN c.tax_id) > 0");
                params.put("digits", filter.text().replaceAll("[ -]", ""));
            }
            where.append(')');
        }
        if (filter.status() != null) {
            where.append(" AND ").append(STATUS).append(" = :status");
            params.put("status", filter.status().name());
        }
        if (filter.plan() != null) {
            where.append(" AND ").append(PLAN).append(" = :plan");
            params.put("plan", filter.plan().name());
        }
        if (filter.situation() != null) {
            where.append(" AND ").append(condition(filter.situation()));
            params.put("soon", Timestamp.from(now.plus(trialEnding)));
        }
        long total = jdbc.sql("SELECT COUNT(*)" + COMPANIES + where).params(params).query(Long.class).single();
        // Lo que vence antes, primero; en el listado general, por nombre.
        String order = filter.situation() == null || filter.situation() == PlatformSituation.COMPLIMENTARY
            ? "LOWER(c.name), c.id" : "s.period_end, c.id";
        params.put("limit", filter.page().size());
        params.put("offset", (long) filter.page().page() * filter.page().size());
        return page(selectCompanies(where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset", params, month),
            filter.page(), total);
    }

    public Optional<CompanyRow> company(long companyId, Instant now, LocalDate month) {
        var params = new HashMap<String, Object>();
        params.put("now", Timestamp.from(now));
        params.put("companyId", companyId);
        return selectCompanies("WHERE c.id = :companyId", params, month).stream().findFirst();
    }

    private List<CompanyRow> selectCompanies(String tail, Map<String, Object> params, LocalDate month) {
        params.put("month", month);
        params.put("serverZone", ZoneId.systemDefault().getId());
        return jdbc.sql("SELECT c.id, c.name, c.legal_name, c.tax_id, c.email, " + PLAN + " AS plan, " + STATUS + " AS status, "
                + "s.period_end, CASE WHEN s.paid AND NOT s.auto_renew THEN s.period_end ELSE s.grace_until END AS blocked_at, "
                + "s.auto_renew, s.failed_renewals, s.complimentary, s.paid, "
                + "(SELECT COUNT(*) - LEAST(1, COUNT(*) FILTER (WHERE m.role = 'ACCOUNTANT')) FROM company_memberships m "
                + "WHERE m.company_id = c.id AND m.status = 'ACTIVE') AS users, "
                + "(SELECT COALESCE(SUM(u.questions), 0) FROM assistant_usage u "
                + "WHERE u.company_id = c.id AND u.month = :month) AS questions, "
                + "(SELECT a.last_used_at FROM company_activity a WHERE a.company_id = c.id) AS last_used_at, "
                + CREATED_AT + " AS created_at" + COMPANIES + tail)
            .params(params)
            .query((rs, n) -> new CompanyRow(rs.getLong("id"), rs.getString("name"), rs.getString("legal_name"),
                rs.getString("tax_id"), rs.getString("email"), SubscriptionPlan.valueOf(rs.getString("plan")),
                SubscriptionStatus.valueOf(rs.getString("status")), instant(rs, "period_end"), instant(rs, "blocked_at"),
                rs.getBoolean("auto_renew"), rs.getInt("failed_renewals"), rs.getInt("users"), rs.getInt("questions"),
                instant(rs, "last_used_at"), instant(rs, "created_at"), rs.getBoolean("complimentary"),
                rs.getBoolean("paid")))
            .list();
    }

    /** {@code approved} nulo = todos. */
    public PageResult<Payment> payments(PageQuery page, Boolean approved) {
        String where = approved == null ? "" : approved ? " WHERE p.approved" : " WHERE NOT p.approved";
        long total = jdbc.sql("SELECT COUNT(*) FROM subscription_payments p JOIN companies c ON c.id = p.company_id" + where)
            .query(Long.class).single();
        return page(jdbc.sql(PAYMENTS + where + " ORDER BY p.created_at DESC, p.id LIMIT :limit OFFSET :offset")
            .param("limit", page.size()).param("offset", (long) page.page() * page.size()).query(PAYMENT).list(), page, total);
    }

    public List<Payment> lastPayments(long companyId, int limit) {
        return jdbc.sql(PAYMENTS + " WHERE p.company_id = :companyId ORDER BY p.created_at DESC, p.id LIMIT :limit")
            .param("companyId", companyId).param("limit", limit).query(PAYMENT).list();
    }

    private static final String PAYMENTS = "SELECT p.id, p.company_id, c.name, p.plan, p.amount, p.currency, p.approved, "
        + "p.decline_reason, p.created_at FROM subscription_payments p JOIN companies c ON c.id = p.company_id";

    private static final RowMapper<Payment> PAYMENT = (rs, n) -> new Payment(rs.getObject("id", UUID.class),
        rs.getLong("company_id"), rs.getString("name"), SubscriptionPlan.valueOf(rs.getString("plan")),
        rs.getBigDecimal("amount"), rs.getString("currency"), rs.getBoolean("approved"), rs.getString("decline_reason"),
        instant(rs, "created_at"));

    public void saveAccess(Access access, UUID actorId, String correlationId) {
        jdbc.sql("""
                INSERT INTO platform_accesses (id, occurred_at, actor_user_id, actor_email, action, company_id, company_name,
                                               reason, correlation_id)
                VALUES (:id, :at, :actorId, :email, :action, :companyId, :companyName, :reason, :correlationId)""")
            .param("id", access.id()).param("at", Timestamp.from(access.occurredAt())).param("actorId", actorId)
            .param("email", access.actorEmail()).param("action", access.action().name())
            .param("companyId", access.companyId()).param("companyName", access.companyName())
            .param("reason", access.reason()).param("correlationId", correlationId).update();
    }

    public boolean accessedSince(UUID actorId, PlatformAction action, Instant since) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM platform_accesses WHERE actor_user_id = :actorId AND action = :action "
                + "AND occurred_at > :since)")
            .param("actorId", actorId).param("action", action.name()).param("since", Timestamp.from(since))
            .query(Boolean.class).single();
    }

    public PageResult<Access> accesses(PageQuery page) {
        long total = jdbc.sql("SELECT COUNT(*) FROM platform_accesses").query(Long.class).single();
        return page(jdbc.sql("SELECT * FROM platform_accesses ORDER BY occurred_at DESC, id LIMIT :limit OFFSET :offset")
            .param("limit", page.size()).param("offset", (long) page.page() * page.size())
            .query((rs, n) -> new Access(rs.getObject("id", UUID.class), instant(rs, "occurred_at"),
                rs.getString("actor_email"), PlatformAction.valueOf(rs.getString("action")),
                rs.getObject("company_id", Long.class), rs.getString("company_name"), rs.getString("reason")))
            .list(), page, total);
    }

    private static String condition(PlatformSituation situation) {
        return switch (situation) {
            case TRIAL_ENDING -> TRIAL_ENDING;
            case RENEWAL_FAILED -> RENEWAL_FAILED;
            case CANCELLATION -> CANCELLATION;
            case COMPLIMENTARY -> "s.complimentary";
        };
    }

    private static <T> PageResult<T> page(List<T> items, PageQuery page, long total) {
        return new PageResult<>(items, page.page(), page.size(), total, Math.toIntExact((total + page.size() - 1) / page.size()));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
