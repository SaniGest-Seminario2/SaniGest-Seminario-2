package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.SaveBrandCommand;
import com.sanigest.catalog.dtos.view.ProductBrand;
import com.sanigest.catalog.exceptions.BrandErrors;
import com.sanigest.catalog.repository.BrandRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Brands of a company's products. */
@Service
public class BrandService {

    private final BrandRepository brands;

    public BrandService(BrandRepository brands) {
        this.brands = brands;
    }

    @Transactional(readOnly = true)
    public List<ProductBrand> list(long companyId) {
        return brands.list(companyId);
    }

    @Transactional(readOnly = true)
    public List<UUID> findMatching(long companyId, String text) {
        return brands.findMatching(companyId, text);
    }

    /**
     * The brand of an item about to be saved, in its transaction.
     *
     * @param brandId   {@code null}: none
     * @param currentId the one the item already has, which can be inactive; {@code null} without one
     * @return {@code null} without a brand
     * @throws ServiceException INVALID_ARGUMENT in {@code brandId}
     */
    @Transactional
    public ProductBrand resolve(long companyId, UUID brandId, UUID currentId) {
        if (brandId == null) return null;
        var brand = brands.findForShare(companyId, brandId).orElseThrow(() -> rejected(BrandErrors.NOT_FOUND));
        if (!brand.active() && !brandId.equals(currentId)) throw rejected(BrandErrors.INACTIVE);
        return brand;
    }

    /** {@code null} without one. */
    @Transactional(readOnly = true)
    public ProductBrand find(long companyId, UUID id) {
        return id == null ? null : brands.find(companyId, id).orElse(null);
    }

    @Transactional
    public ProductBrand create(SaveBrandCommand values) {
        UUID id = UUID.randomUUID();
        requireUniqueName(() -> brands.insert(id, values));
        return brands.findForShare(values.companyId(), id).orElseThrow();
    }

    @Transactional
    public ProductBrand update(UUID id, SaveBrandCommand values, long expectedVersion) {
        brands.findForShare(values.companyId(), id).orElseThrow(BrandErrors::notFound);
        requireUniqueName(() -> {
            if (!brands.update(id, values, expectedVersion)) throw BrandErrors.versionConflict();
        });
        return brands.findForShare(values.companyId(), id).orElseThrow();
    }

    /** The unique index is the guarantee, also between two simultaneous creations. */
    private static void requireUniqueName(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException exception) {
            String cause = String.valueOf(exception.getMostSpecificCause().getMessage());
            if (cause.contains("uk_product_brands_name")) throw BrandErrors.duplicateName();
            throw exception;
        }
    }

    private static ServiceException rejected(String error) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, "brandId: " + error);
    }
}
