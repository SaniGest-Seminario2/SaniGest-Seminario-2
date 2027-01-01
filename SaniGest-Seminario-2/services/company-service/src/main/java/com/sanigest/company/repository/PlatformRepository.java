package com.sanigest.company.repository;

import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.PlatformViews.Access;
import com.sanigest.company.dtos.view.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.view.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.view.PlatformViews.Month;
import com.sanigest.company.dtos.view.PlatformViews.Payment;
import com.sanigest.company.enums.action.PlatformAction;
import com.sanigest.company.enums.status.PlatformSituation;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.paging.PageResult;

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

/** Platform panel queries over <b>every</b> company. Only {@code PlatformAdministrationService} uses them. */
@Repository
public class PlatformRepository {

    /** Same rule as {@code CompanySubscription.status}; a test checks that they match. */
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
    /** Same rule as {@code CompanySubscription.getPlan}. */
    private static final String PLAN = "CASE WHEN s.complimentary THEN 'PRO' ELSE s.plan END";

    private static final String COMPANIES = " FROM companies c JOIN company_subscriptions s ON s.company_id = c.id ";

    private static final String ZONE = "America/Santo_Domingo";
    /** {@code companies.created_at} has no zone: it is the service's local time. */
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
            .query(resultSet -> {
                counts.put(SubscriptionStatus.valueOf(resultSet.getString("status")), resultSet.getInt("total"));
            });
        return counts;
    }

    /** Companies that will be charged again on their own, by the plan they will be charged for. */
    public Map<SubscriptionPlan, Integer> renewingByPlan(Instant now) {
        var counts = new EnumMap<SubscriptionPlan, Integer>(SubscriptionPlan.class);
        jdbc.sql("SELECT s.next_plan, COUNT(*) AS total" + COMPANIES
                + "WHERE NOT s.suspended AND s.paid AND s.auto_renew AND s.grace_until > :now GROUP BY 1")
            .param("now", Timestamp.from(now))
            .query(resultSet -> {
                counts.put(SubscriptionPlan.valueOf(resultSet.getString("next_plan")), resultSet.getInt("total"));
            });
        return counts;
    }

    public int count(PlatformSituation situation, Instant now, Duration trialEnding) {
        return jdbc.sql("SELECT COUNT(*)" + COMPANIES + "WHERE " + sqlCondition(situation))
            .params(Map.of("now", Timestamp.from(now), "soon", Timestamp.from(now.plus(trialEnding))))
            .query(Integer.class).single();
    }

    /**
     * {@code [ended, paid]}: trials already decided (they expired or paid before) and how many ever paid. Companies
     * without a trial, because that RNC already used it, do not count; neither do those using Pro at no cost.
     */
    public int[] trialOutcome(Instant now) {
        return jdbc.sql("""
                SELECT COUNT(*) FILTER (WHERE converted OR period_end <= :now), COUNT(*) FILTER (WHERE converted)
                FROM (SELECT s.period_end, EXISTS (SELECT 1 FROM subscription_payments p
                          WHERE p.company_id = s.company_id AND p.approved) AS converted
                      FROM company_subscriptions s
                      WHERE NOT s.complimentary AND EXISTS (SELECT 1 FROM subscription_trials t WHERE t.company_id = s.company_id)) x""")
            .param("now", Timestamp.from(now))
            .query((resultSet, rowNumber) -> new int[] {resultSet.getInt(1), resultSet.getInt(2)}).single();
    }

    /**
     * Last {@code months} months, including the current one. A cancellation is turning off renewal: changing the
     * next plan with renewal already off, or upgrading the plan, does not count as another one.
     */
    public List<Month> findMonths(LocalDate currentMonth, int months) {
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
            .query((resultSet, rowNumber) -> new Month(YearMonth.from(resultSet.getObject("month", LocalDate.class)),
                resultSet.getInt("new_companies"),
                resultSet.getInt("cancellations"), resultSet.getBigDecimal("collected"))).list();
    }

    public PageResult<CompanyRow> findCompanies(CompanyFilter filter, Instant now, Duration trialEnding,
        LocalDate month) {
        var params = new HashMap<String, Object>();
        params.put("now", Timestamp.from(now));
        var where = new StringBuilder("WHERE TRUE");
        if (!filter.text().isEmpty()) {
            // POSITION and not LIKE: a "%" typed in the search is just text.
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
            where.append(" AND ").append(sqlCondition(filter.situation()));
            params.put("soon", Timestamp.from(now.plus(trialEnding)));
        }
        long total = jdbc.sql("SELECT COUNT(*)" + COMPANIES + where).params(params).query(Long.class).single();
        // What expires earlier, first; in the general list, by name.
        String order = filter.situation() == null || filter.situation() == PlatformSituation.COMPLIMENTARY
            ? "LOWER(c.name), c.id" : "s.period_end, c.id";
        params.put("limit", filter.page().size());
        params.put("offset", (long) filter.page().page() * filter.page().size());
        return toPage(selectCompanies(where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset", params, month),
            filter.page(), total);
    }

    public Optional<CompanyRow> findCompany(long companyId, Instant now, LocalDate month) {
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
            .query((resultSet, rowNumber) -> new CompanyRow(resultSet.getLong("id"), resultSet.getString("name"),
                resultSet.getString("legal_name"),
                resultSet.getString("tax_id"), resultSet.getString("email"),
                SubscriptionPlan.valueOf(resultSet.getString("plan")),
                SubscriptionStatus.valueOf(resultSet.getString("status")), readInstant(resultSet, "period_end"),
                readInstant(resultSet, "blocked_at"),
                resultSet.getBoolean("auto_renew"), resultSet.getInt("failed_renewals"), resultSet.getInt("users"),
                resultSet.getInt("questions"),
                readInstant(resultSet, "last_used_at"), readInstant(resultSet, "created_at"),
                resultSet.getBoolean("complimentary"),
                resultSet.getBoolean("paid")))
            .list();
    }

    /** Null {@code approved} = all. */
    public PageResult<Payment> findPayments(PageQuery page, Boolean approved) {
        String where = approved == null ? "" : approved ? " WHERE p.approved" : " WHERE NOT p.approved";
        long total = jdbc.sql("SELECT COUNT(*) FROM subscription_payments p JOIN companies c ON c.id = p.company_id" + where)
            .query(Long.class).single();
        return toPage(jdbc.sql(PAYMENTS + where + " ORDER BY p.created_at DESC, p.id LIMIT :limit OFFSET :offset")
            .param("limit", page.size()).param("offset", (long) page.page() * page.size()).query(PAYMENT).list(), page, total);
    }

    public List<Payment> lastPayments(long companyId, int limit) {
        return jdbc.sql(PAYMENTS + " WHERE p.company_id = :companyId ORDER BY p.created_at DESC, p.id LIMIT :limit")
            .param("companyId", companyId).param("limit", limit).query(PAYMENT).list();
    }

    private static final String PAYMENTS = "SELECT p.id, p.company_id, c.name, p.plan, p.amount, p.currency, p.approved, "
        + "p.decline_reason, p.created_at FROM subscription_payments p JOIN companies c ON c.id = p.company_id";

    private static final RowMapper<Payment> PAYMENT =
        (resultSet, rowNumber) -> new Payment(resultSet.getObject("id", UUID.class),
        resultSet.getLong("company_id"), resultSet.getString("name"),
        SubscriptionPlan.valueOf(resultSet.getString("plan")),
        resultSet.getBigDecimal("amount"), resultSet.getString("currency"), resultSet.getBoolean("approved"),
        resultSet.getString("decline_reason"),
        readInstant(resultSet, "created_at"));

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

    public PageResult<Access> findAccesses(PageQuery page) {
        long total = jdbc.sql("SELECT COUNT(*) FROM platform_accesses").query(Long.class).single();
        return toPage(jdbc.sql("SELECT * FROM platform_accesses ORDER BY occurred_at DESC, id LIMIT :limit OFFSET :offset")
            .param("limit", page.size()).param("offset", (long) page.page() * page.size())
            .query((resultSet, rowNumber) -> new Access(resultSet.getObject("id", UUID.class),
                readInstant(resultSet, "occurred_at"),
                resultSet.getString("actor_email"), PlatformAction.valueOf(resultSet.getString("action")),
                resultSet.getObject("company_id", Long.class), resultSet.getString("company_name"),
                resultSet.getString("reason")))
            .list(), page, total);
    }

    private static String sqlCondition(PlatformSituation situation) {
        return switch (situation) {
            case TRIAL_ENDING -> TRIAL_ENDING;
            case RENEWAL_FAILED -> RENEWAL_FAILED;
            case CANCELLATION -> CANCELLATION;
            case COMPLIMENTARY -> "s.complimentary";
        };
    }

    private static <T> PageResult<T> toPage(List<T> items, PageQuery page, long total) {
        return new PageResult<>(items, page.page(), page.size(), total, Math.toIntExact((total + page.size() - 1) / page.size()));
    }

    private static Instant readInstant(ResultSet resultSet, String column) throws SQLException {
        Timestamp value = resultSet.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
