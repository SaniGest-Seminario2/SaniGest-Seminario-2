package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.ImportResult;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.StockMovement;
import com.sanigest.catalog.dtos.StockMovementQuery;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.enums.StockMovementKind;
import com.sanigest.catalog.messaging.ProductCostOutbox;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.catalog.repository.ProductSkuCounter;
import com.sanigest.catalog.repository.StockHistory;
import com.sanigest.catalog.repository.ProductSpecifications;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de productos y servicios. No hace llamadas remotas: la identidad, la autorización y el proveedor los
 * resuelve {@link ProductFacade} antes de abrir la transacción.
 */
@Service
public class ProductService {

    static final String DUPLICATE_SKU = "Ya existe un artículo con ese SKU en la empresa";
    static final String VERSION_CONFLICT =
        "El artículo fue modificado por otro usuario; recárgalo antes de guardar";
    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "El artículo no existe en la empresa";

    private static final String UNIQUE_SKU_INDEX = "uk_products_company_sku";

    private final ProductRepository repository;
    private final ProductSkuCounter skuCounter;
    private final StockHistory history;
    private final ProductCostOutbox costs;

    public ProductService(ProductRepository repository, ProductSkuCounter skuCounter, StockHistory history,
            ProductCostOutbox costs) {
        this.repository = repository;
        this.skuCounter = skuCounter;
        this.history = history;
        this.costs = costs;
    }

    /**
     * La comprobación previa da un mensaje claro en el caso habitual; el índice único {@code uk_products_company_sku} es
     * la garantía ante dos altas concurrentes con el mismo SKU. La existencia inicial es el primer movimiento del
     * historial.
     */
    @Transactional
    public Product create(CreateProductCommand command, UUID actorId) {
        String sku = command.sku();
        if (sku == null) {
            sku = generateSku(command);
        } else if (repository.existsBySku(command.companyId(), sku)) {
            throw duplicateSku();
        }
        var product = save(Product.create(command, sku, actorId));
        BigDecimal stock = product.getCurrentStock();
        if (stock != null && stock.signum() > 0) {
            history.append(product.getCompanyId(), product.getId(), StockMovementKind.INITIAL, stock, stock, null, null,
                product.getCreatedAt());
        }
        costs.recorded(product);
        return product;
    }

    /**
     * Alta de varios artículos en una transacción, omitiendo los que ya existen: el mismo SKU o, sin SKU, el mismo
     * nombre. Uno repetido dentro de {@code rows} se registra una vez. Las importaciones de una empresa se serializan:
     * repetir una que aún no terminó tampoco duplica.
     *
     * @param validateOnly comprueba sin registrar nada
     */
    @Transactional
    public ImportResult importAll(long companyId, List<CreateProductCommand> rows, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) {
            repository.lock("import-products-" + companyId);
        }
        var skus = new HashSet<>(repository.findExistingSkus(companyId,
            rows.stream().map(CreateProductCommand::sku).filter(Objects::nonNull).map(ProductService::key).toList()));
        var names = new HashSet<>(repository.findExistingNames(companyId,
            rows.stream().filter(row -> row.sku() == null).map(row -> key(row.name())).toList()));
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<CreateProductCommand>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.sku() == null ? names.add(key(row.name())) : skus.add(key(row.sku()))) {
                added.add(row);
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) {
            // Primero los que traen SKU: uno generado no puede quitarle el suyo a una fila posterior.
            added.sort(Comparator.comparing(row -> row.sku() == null));
            added.forEach(row -> create(row, actorId));
        }
        return new ImportResult(added.size(), existing);
    }

    private static String key(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public Product get(long companyId, UUID productId) {
        return repository.findByCompanyIdAndId(companyId, productId).orElseThrow(ProductService::notFound);
    }

    /** Historial de existencias. NOT_FOUND si el artículo no existe en la empresa. */
    @Transactional(readOnly = true)
    public PageResult<StockMovement> movements(StockMovementQuery query) {
        get(query.companyId(), query.productId());
        return history.page(query);
    }

    @Transactional(readOnly = true)
    public ProductSummary summary(long companyId) {
        return repository.summarize(companyId);
    }

    /**
     * Bloquea la fila y aplica concurrencia optimista con la versión que leyó el cliente. Un guardado sin cambios no
     * escribe ni sube la versión. El flush inmediato detecta aquí un SKU registrado a la vez por otra transacción y deja
     * la versión y la fecha nuevas en la entidad devuelta.
     */
    @Transactional
    public Product update(UpdateProductCommand command) {
        var values = command.values();
        var product = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.productId())
            .orElseThrow(ProductService::notFound);
        if (product.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        ProductPolicy.checkChange(product, values);
        String sku = values.sku();
        if (sku == null) {
            sku = generateSku(values);
        } else if (repository.existsBySkuInAnother(command.companyId(), sku, command.productId())) {
            throw duplicateSku();
        }
        BigDecimal cost = product.getCost();
        product.update(values, sku);
        var saved = save(product);
        if (cost.compareTo(saved.getCost()) != 0) costs.recorded(saved);
        return saved;
    }

    /**
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción. El {@code id} desempata el orden
     * para que la paginación sea estable entre páginas.
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(ProductQuery query, Function<Product, T> mapper) {
        Sort sort = query.sort() == ProductSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(ProductSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return PageResult.of(page, mapper);
    }

    /** Siguiente número libre: salta los SKU que el usuario ya escribió a mano con la misma forma. */
    private String generateSku(CreateProductCommand command) {
        String sku;
        do {
            sku = command.type().sku(skuCounter.next(command.companyId()));
        } while (repository.existsBySku(command.companyId(), sku));
        return sku;
    }

    private Product save(Product product) {
        try {
            return repository.saveAndFlush(product);
        } catch (DataIntegrityViolationException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains(UNIQUE_SKU_INDEX)) throw duplicateSku();
            throw e;
        }
    }

    private static ServiceException duplicateSku() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SKU);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
