package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class LedgerService {
    private final LedgerRepository repository;

    @Inject
    LedgerService(LedgerRepository repository) {
        this.repository = repository;
    }

    public List<Portfolio> portfolios(UUID ownerId) {
        return repository.withConnection(connection -> repository.portfolios(connection, ownerId));
    }

    @Transactional
    public Portfolio createPortfolio(UUID ownerId, PortfolioInput body) {
        PortfolioInput input = LedgerValidation.portfolio(body);
        return repository.withConnection(connection -> repository.insertPortfolio(connection, ownerId, input)
            .orElseThrow(() -> ApiProblem.conflict("This portfolio ID already exists.")));
    }

    public Portfolio portfolio(String id) {
        return repository.withConnection(connection -> requirePortfolio(connection, id, false));
    }

    @Transactional
    public Portfolio renamePortfolio(UUID ownerId, String id, PortfolioName body) {
        String name = LedgerValidation.portfolioName(body == null ? null : body.name());
        return repository.withConnection(connection -> repository.renamePortfolio(connection, ownerId, id, name));
    }

    @Transactional
    public void deletePortfolio(UUID ownerId, String id) {
        repository.withConnection(connection -> {
            repository.deleteEmptyPortfolio(connection, ownerId, id);
            return null;
        });
    }

    public LedgerOverview overview(String portfolioId) {
        return repository.withConnection(connection -> {
            requirePortfolio(connection, portfolioId, false);
            return repository.overview(connection, portfolioId);
        });
    }

    @Transactional
    public EntryPage entries(String portfolioId, LocalDate from, LocalDate to, BookingType type, String instrumentId,
                             String query, boolean newestFirst, int limit, int offset) {
        checkPage(limit, offset);
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiProblem.badRequest("The from date must be on or before the to date.");
        }
        EntryFilter filter = new EntryFilter(from, to, type,
            LedgerValidation.optionalIdentifier(instrumentId, 96, "Instrument ID"), LedgerValidation.searchTerm(query), newestFirst, limit, offset);
        return repository.withConnection(connection -> {
            requirePortfolio(connection, portfolioId, false);
            return repository.entries(connection, portfolioId, filter);
        });
    }

    public Entry entry(String portfolioId, UUID id) {
        return repository.withConnection(connection -> repository.entry(connection, portfolioId, id)
            .orElseThrow(() -> ApiProblem.notFound("Transaction not found.")));
    }

    @Transactional
    public Entry createEntry(String portfolioId, EntryInput body) {
        return createEntry(portfolioId, currency -> new LedgerValidation.Conversion(body, null));
    }

    @Transactional
    public Entry createForeign(String portfolioId, ForeignBooking request) {
        return createEntry(portfolioId, currency -> LedgerValidation.foreign(currency, request));
    }

    private Entry createEntry(String portfolioId, Function<String, LedgerValidation.Conversion> settle) {
        return repository.withConnection(connection -> {
            Portfolio portfolio = requirePortfolio(connection, portfolioId, true);
            var conversion = settle.apply(portfolio.baseCurrency());
            var settlement = conversion.original();
            EntryInput input = LedgerValidation.entry(conversion.booked(), portfolio.baseCurrency(), false);
            if (input.instrumentId() != null
                && !repository.instruments(connection, List.of(input.instrumentId()), List.of()).containsKey(input.instrumentId())) {
                throw ApiProblem.badRequest("Transaction references an unknown instrument.");
            }

            if (input.externalReference() != null) {
                Entry earlier = repository.existingByReference(connection, portfolioId, Source.MANUAL, List.of(input.externalReference()))
                    .get(input.externalReference());
                if (earlier != null) {
                    if (!ImportPlan.sameFinancialEntry(earlier.input(), input) || !ImportPlan.sameSettlement(earlier.settlement(), settlement)) {
                        throw ApiProblem.conflict("The external reference belongs to a different transaction.");
                    }
                    return earlier;
                }
            }
            return repository.insertManual(connection, portfolioId, input, settlement, null);
        });
    }

    public List<Split> splits(String portfolioId) {
        return repository.withConnection(connection -> repository.splits(connection,portfolioId));
    }

    @Transactional
    public Entry applySplit(String portfolioId, UUID actionId, ApplySplit request) {
        return repository.withConnection(connection -> {
            var portfolio = requirePortfolio(connection,portfolioId,true);
            var split = repository.splits(connection,portfolioId).stream().filter(s -> s.actionId().equals(actionId))
                    .findFirst().orElseThrow(() -> ApiProblem.notFound("Kein Bestand vor diesem Ex-Tag."));
            if (split.state().equals("APPLIED")) return repository.entry(connection,portfolioId,split.entryId()).orElseThrow();
            var before = new BigDecimal(split.beforeUnits());
            if (!split.state().equals("AVAILABLE") || request == null || request.expectedUnits() == null
                    || request.expectedUnits().compareTo(before) != 0)
                throw ApiProblem.conflict("Split nicht verfügbar oder Bestand geändert. Bitte neu laden und prüfen.");
            var delta = new BigDecimal(split.afterUnits()).subtract(before);
            var row = new EntryInput(split.instrumentId(),split.exDate(),null,BookingType.SPLIT,BigDecimal.ZERO,
                    BigDecimal.ZERO,delta,null,portfolio.baseCurrency(),null,
                    "Split " + split.newUnits() + " für " + split.oldUnits() + " · " + split.source());
            return repository.insertManual(connection,portfolioId,LedgerValidation.entry(row,portfolio.baseCurrency(),false),null,actionId);
        });
    }

    @Transactional
    public void voidEntry(String portfolioId, UUID id, UUID userId, String reason) {
        repository.withConnection(connection -> {
            requirePortfolio(connection, portfolioId, true);
            if (!repository.voidEntry(connection, portfolioId, id, userId, LedgerValidation.note(reason))) {
                throw ApiProblem.notFound("Transaction not found.");
            }
            return null;
        });
    }

    Portfolio requirePortfolio(Connection connection, String id, boolean lock) throws SQLException {
        return repository.portfolio(connection, id, lock).orElseThrow(() -> ApiProblem.notFound("Portfolio not found."));
    }

    static void checkPage(int limit, int offset) {
        if (limit < 1 || limit > 1000 || offset < 0) {
            throw ApiProblem.badRequest("Use a limit from 1 to 1000 and a non-negative offset.");
        }
    }

}
