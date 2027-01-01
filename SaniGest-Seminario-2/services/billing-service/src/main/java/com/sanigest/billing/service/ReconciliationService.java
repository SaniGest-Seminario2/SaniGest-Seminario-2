package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.view.Reconciliation;
import com.sanigest.billing.dtos.view.ReconciliationPeriod;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.ReconciledMovement;
import com.sanigest.billing.entity.StatementLine;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.exceptions.ReconciliationErrors;
import com.sanigest.billing.repository.ManualMovementRepository;
import com.sanigest.billing.repository.MoneyAccountRepository;
import com.sanigest.billing.repository.MovementRepository;
import com.sanigest.billing.repository.ReconciledMovementRepository;
import com.sanigest.billing.repository.StatementLineRepository;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.matcher.ReconciliationMatcher;
import com.sanigest.billing.utils.matcher.ReconciliationMatcher.Item;
import com.sanigest.billing.utils.specification.MovementSpecifications;
import com.sanigest.billing.utils.text.MovementTexts;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bank reconciliation. The changes to an account are serialized with a lock per account; voiding a manual movement,
 * which does not take it, is excluded by locking its row ({@link MovementService#voidMovement}).
 */
@Service
public class ReconciliationService {

    private static final BigDecimal ZERO = InvoiceCalculator.ZERO;

    private final StatementLineRepository lines;
    private final ReconciledMovementRepository reconciled;
    private final MovementRepository movements;
    private final ManualMovementRepository manual;
    private final MoneyAccountRepository accounts;
    private final Clock clock;

    public ReconciliationService(StatementLineRepository lines, ReconciledMovementRepository reconciled,
            MovementRepository movements, ManualMovementRepository manual, MoneyAccountRepository accounts, Clock clock) {
        this.lines = lines;
        this.reconciled = reconciled;
        this.movements = movements;
        this.manual = manual;
        this.accounts = accounts;
        this.clock = clock;
    }

    /**
     * Records the rows, already validated, skipping those that exist.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, UUID accountId, List<StatementRow> rows, UUID actorId, boolean validateOnly) {
        requireAccount(companyId, accountId);
        if (!validateOnly) lock(accountId);
        Set<StatementRow> seen = lines.findByCompanyIdAndAccountIdAndDateIn(companyId, accountId,
                rows.stream().map(StatementRow::date).collect(Collectors.toSet()))
            .stream().map(StatementLine::toRow).collect(Collectors.toCollection(HashSet::new));
        var now = clock.instant();
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<StatementLine>();
        for (int i = 0; i < rows.size(); i++) {
            if (seen.add(rows.get(i))) added.add(new StatementLine(companyId, accountId, rows.get(i), actorId, now));
            else existing.add(i);
        }
        if (!validateOnly) lines.saveAllAndFlush(added);
        return new ImportResult(added.size(), existing);
    }

    /** @param onlyReconciled {@code null} = all the lines */
    @Transactional(readOnly = true)
    public Reconciliation get(ReconciliationPeriod reconciliationPeriod, Boolean onlyReconciled, int page, int size) {
        requireAccount(reconciliationPeriod.companyId(), reconciliationPeriod.accountId());
        var found = lines.findPeriod(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from(), reconciliationPeriod.to(), onlyReconciled, PageRequest.of(page, size));
        var suggestions = suggestMatches(reconciliationPeriod);
        var movementsOf = movementsOf(reconciliationPeriod.companyId(), found.getContent());
        var totals = lines.calculateTotals(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from(), reconciliationPeriod.to());
        var net = movements.netOf(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from(), reconciliationPeriod.to());
        return new Reconciliation(
            PageResult.of(found, line -> new Reconciliation.Line(line, movementsOf.getOrDefault(line.getId(), List.of()),
                suggestions.get(line.getId()))),
            new Reconciliation.Summary(totals.getLines(), totals.getPending(), suggestions.size(),
                movements.countUnreconciled(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
                    reconciliationPeriod.from(), reconciliationPeriod.to()),
                totals.getNet() == null ? ZERO : totals.getNet(), net == null ? ZERO : net));
    }

    @Transactional(readOnly = true)
    public PageResult<Movement> pendingMovements(ReconciliationPeriod reconciliationPeriod, String text, int page,
        int size) {
        requireAccount(reconciliationPeriod.companyId(), reconciliationPeriod.accountId());
        var search = MovementTexts.search(text);
        return PageResult.of(movements.searchUnreconciled(reconciliationPeriod.companyId(),
            reconciliationPeriod.accountId(), reconciliationPeriod.from(), reconciliationPeriod.to(),
            MovementSpecifications.likePattern(search.key()), search,
            MovementSpecifications.likePattern(search.number()),
            PageRequest.of(page, size)), Function.identity());
    }

    /** @param movementIds without repeats */
    @Transactional
    public Reconciliation.Line reconcile(long companyId, UUID accountId, UUID lineId, Set<UUID> movementIds, String actorName) {
        requireAccount(companyId, accountId);
        lock(accountId);
        var line = requireLine(companyId, accountId, lineId);
        if (line.isReconciled() || reconciled.existsByAccountIdAndMovementIdIn(accountId, movementIds)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReconciliationErrors.ALREADY_RECONCILED);
        }
        var chosen = lockedMovements(companyId, movementIds).stream()
            .filter(movement -> !movement.isVoided() && movement.touches(accountId)).toList();
        if (chosen.size() != movementIds.size()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.UNKNOWN_MOVEMENT);
        var total = chosen.stream().map(movement -> movement.amountIn(accountId)).reduce(ZERO, BigDecimal::add);
        if (total.compareTo(line.getAmount()) != 0) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.DIFFERENT_TOTAL);
        save(accountId, line, chosen, actorName);
        return new Reconciliation.Line(line, chosen, null);
    }

    /** @return how many lines were reconciled */
    @Transactional
    public int reconcileSuggested(ReconciliationPeriod reconciliationPeriod, String actorName) {
        requireAccount(reconciliationPeriod.companyId(), reconciliationPeriod.accountId());
        lock(reconciliationPeriod.accountId());
        var suggestions = suggestMatches(reconciliationPeriod);
        if (suggestions.isEmpty()) return 0;
        // One voided between the proposal and the lock is left out.
        var valid = lockedMovements(reconciliationPeriod.companyId(),
            suggestions.values().stream().map(Movement::getId).toList()).stream()
            .filter(movement -> !movement.isVoided()).collect(Collectors.toMap(Movement::getId, Function.identity()));
        int count = 0;
        for (var line : lines.findAllById(suggestions.keySet())) {
            var movement = valid.get(suggestions.get(line.getId()).getId());
            if (movement == null) continue;
            save(reconciliationPeriod.accountId(), line, List.of(movement), actorName);
            count++;
        }
        return count;
    }

    @Transactional
    public StatementLine undo(long companyId, UUID accountId, UUID lineId) {
        requireAccount(companyId, accountId);
        lock(accountId);
        var line = requireLine(companyId, accountId, lineId);
        reconciled.deleteByLineId(lineId);
        line.undo();
        return line;
    }

    /** @return how many lines were deleted */
    @Transactional
    public int deletePending(ReconciliationPeriod reconciliationPeriod) {
        requireAccount(reconciliationPeriod.companyId(), reconciliationPeriod.accountId());
        lock(reconciliationPeriod.accountId());
        return lines.deletePending(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from(), reconciliationPeriod.to());
    }

    /**
     * Proposal for each pending line of the period. It is calculated with what surrounds the period: a line from the
     * previous month that also fits the movement makes it doubtful.
     */
    private Map<UUID, Movement> suggestMatches(ReconciliationPeriod reconciliationPeriod) {
        int margin = ReconciliationMatcher.DAYS_BEFORE + ReconciliationMatcher.DAYS_AFTER;
        var pending = lines.findPending(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from().minusDays(margin), reconciliationPeriod.to().plusDays(margin));
        if (pending.isEmpty()) return Map.of();
        var candidates = movements.findUnreconciled(reconciliationPeriod.companyId(), reconciliationPeriod.accountId(),
            reconciliationPeriod.from().minusDays(2L * margin),
            reconciliationPeriod.to().plusDays(2L * margin));
        var pairs = ReconciliationMatcher.suggest(
            pending.stream().map(statementLine -> new Item(statementLine.getId(), statementLine.getDate(),
                statementLine.getAmount(), statementLine.getReference())).toList(),
            candidates.stream().map(movement -> new Item(movement.getId(), movement.getDate(),
                movement.amountIn(reconciliationPeriod.accountId()), movement.getReference())).toList());
        var byId = candidates.stream().collect(Collectors.toMap(Movement::getId, Function.identity()));
        return pending.stream()
            .filter(statementLine -> pairs.containsKey(statementLine.getId()) && !statementLine.getDate()
                .isBefore(reconciliationPeriod.from()) && !statementLine.getDate().isAfter(reconciliationPeriod.to()))
            .collect(Collectors.toMap(StatementLine::getId,
                statementLine -> byId.get(pairs.get(statementLine.getId()))));
    }

    private Map<UUID, List<Movement>> movementsOf(long companyId, List<StatementLine> page) {
        var ids = page.stream().filter(StatementLine::isReconciled).map(StatementLine::getId).toList();
        if (ids.isEmpty()) return Map.of();
        var links = reconciled.findByLineIdIn(ids);
        var byId = movements.findByCompanyIdAndIdIn(companyId, links.stream().map(ReconciledMovement::getMovementId).toList())
            .stream().collect(Collectors.toMap(Movement::getId, Function.identity()));
        return links.stream().filter(link -> byId.containsKey(link.getMovementId())).collect(Collectors.groupingBy(
            ReconciledMovement::getLineId, Collectors.mapping(link -> byId.get(link.getMovementId()), Collectors.toList())));
    }

    /** The manual ones, with their row locked before reading them: they are not voided while being reconciled. */
    private List<Movement> lockedMovements(long companyId, Collection<UUID> ids) {
        manual.lockAll(companyId, ids);
        return movements.findByCompanyIdAndIdIn(companyId, ids);
    }

    private void save(UUID accountId, StatementLine line, List<Movement> chosen, String actorName) {
        reconciled.saveAll(chosen.stream()
            .map(movement -> new ReconciledMovement(accountId, movement.getId(), line.getId())).toList());
        line.reconcile(actorName, clock.instant());
    }

    private StatementLine requireLine(long companyId, UUID accountId, UUID lineId) {
        return lines.findByCompanyIdAndAccountIdAndId(companyId, accountId, lineId).orElseThrow(ReconciliationErrors::lineNotFound);
    }

    private void requireAccount(long companyId, UUID accountId) {
        var account = accounts.findByCompanyIdAndId(companyId, accountId).orElseThrow(MoneyAccountErrors::notFound);
        if (account.getType() == MoneyAccountType.CASH) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.CASH_ACCOUNT);
    }

    private void lock(UUID accountId) {
        lines.lock("reconciliation-" + accountId);
    }
}
