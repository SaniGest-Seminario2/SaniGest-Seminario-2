package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.repository.InvoiceQuotaRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.security.jwt.PlatformAccess;

import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/**
 * Invoice usage for the platform panel. It does not check company permissions: it requires {@link PlatformAccess} and
 * an active account. company-service, which serves each screen of the panel, records the access.
 */
@Service
public class PlatformUsageFacade {

    private static final int MAX_COMPANIES = 100;

    private final InvoiceQuotaRepository quota;
    private final CurrentUserResolver currentUser;

    public PlatformUsageFacade(InvoiceQuotaRepository quota, CurrentUserResolver currentUser) {
        this.quota = quota;
        this.currentUser = currentUser;
    }

    /** Issued this month by each company; those that issued none do not appear. */
    public Map<Long, Integer> issuedThisMonth(Jwt jwt, List<Long> companyIds) {
        PlatformAccess.findDenialReason(jwt).ifPresent(reason -> {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, reason);
        });
        currentUser.resolve("Bearer " + jwt.getTokenValue());
        if (companyIds.isEmpty() || companyIds.size() > MAX_COMPANIES) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "companyIds: countBetween(min=1|max=" + MAX_COMPANIES + ")");
        }
        return quota.issuedThisMonth(companyIds);
    }
}
