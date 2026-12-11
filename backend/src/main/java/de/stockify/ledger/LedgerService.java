package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class LedgerService {
    private static final int MAX_IMPORT_ENTRIES = 20_000;
    private static final int MAX_IMPORT_INSTRUMENTS = 2_000;

    @Inject PendingImports pending;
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
    public EntryPage entries(String portfolioId, LocalDate from, LocalDate to, BookingType type, String instrumentId, int limit, int offset) {
        checkPage(limit, offset);
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiProblem.badRequest("The from date must be on or before the to date.");
        }
        EntryFilter filter = new EntryFilter(from, to, type,
            LedgerValidation.optionalIdentifier(instrumentId, 96, "Instrument ID"), limit, offset);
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
        return repository.withConnection(connection -> {
            Portfolio portfolio = requirePortfolio(connection, portfolioId, true);
            EntryInput input = LedgerValidation.entry(body, portfolio.baseCurrency(), false);
            if (input.instrumentId() != null
                && !repository.instruments(connection, List.of(input.instrumentId()), List.of()).containsKey(input.instrumentId())) {
                throw ApiProblem.badRequest("Transaction references an unknown instrument.");
            }

            if (input.externalReference() != null) {
                Entry earlier = repository.existingByReference(connection, portfolioId, Source.MANUAL, List.of(input.externalReference()))
                    .get(input.externalReference());
                if (earlier != null) {
                    if (!ImportPlan.sameFinancialEntry(earlier.input(), input)) {
                        throw ApiProblem.conflict("The external reference belongs to a different transaction.");
                    }
                    return earlier;
                }
            }
            return repository.insertManual(connection, portfolioId, input);
        });
    }

    @Transactional
    public void deleteEntry(String portfolioId, UUID id) {
        repository.withConnection(connection -> {
            requirePortfolio(connection, portfolioId, true);
            if (!repository.voidEntry(connection, portfolioId, id)) {
                throw ApiProblem.notFound("Transaction not found.");
            }
            return null;
        });
    }

    @Transactional
    public ImportResult preview(String portfolioId, ImportInput body) {
        return repository.withConnection(connection -> importBatch(connection, portfolioId, body, false));
    }

    @Transactional
    public ImportResult commit(String portfolioId, ImportInput body) {
        return repository.withConnection(connection -> importBatch(connection, portfolioId, body, true));
    }

    public List<ImportBatch> imports(String portfolioId, int limit, int offset) {
        checkPage(limit, offset);
        return repository.withConnection(connection -> {
            requirePortfolio(connection, portfolioId, false);
            return repository.batches(connection, portfolioId, limit, offset);
        });
    }

    private ImportResult importBatch(Connection connection, String portfolioId, ImportInput body, boolean commit) throws SQLException {
        Portfolio portfolio = requirePortfolio(connection, portfolioId, commit);
        if (body == null || body.source() == null || body.source() == Source.MANUAL) {
            throw ApiProblem.badRequest("An import source of TRADE_REPUBLIC or CSV is required.");
        }
        String filename = LedgerValidation.filename(body.filename());
        if (body.transactions() == null || body.transactions().isEmpty() || body.transactions().size() > MAX_IMPORT_ENTRIES) {
            throw ApiProblem.badRequest("An import must contain between 1 and " + MAX_IMPORT_ENTRIES + " transactions.");
        }
        if (body.instruments() != null && body.instruments().size() > MAX_IMPORT_INSTRUMENTS) {
            throw ApiProblem.badRequest("An import may contain at most " + MAX_IMPORT_INSTRUMENTS + " instruments.");
        }

        List<EntryInput> normalizedEntries = body.transactions().stream()
            .map(row -> LedgerValidation.entry(row, portfolio.baseCurrency(), true)).toList();
        Catalog catalog = catalog(connection, body.source(), normalizedEntries, body.instruments() == null ? List.of() : body.instruments());
        Set<String> unresolvedGroups = normalizedEntries.stream()
            .filter(row -> row.instrumentId()!=null && (!catalog.aliases().containsKey(row.instrumentId())
                || catalog.newInstruments().containsKey(catalog.aliases().get(row.instrumentId()))))
            .map(row -> ImportPlan.group(body.source(),row.externalReference())).collect(Collectors.toSet());
        var waiting = new ArrayList<EntryInput>();
        var entries = new ArrayList<EntryInput>();
        for (var entry : normalizedEntries) {
            if (unresolvedGroups.contains(ImportPlan.group(body.source(),entry.externalReference()))) waiting.add(entry);
            else entries.add(catalog.resolve(entry));
        }
        UUID pendingId = null;
        if (commit && !waiting.isEmpty()) {
            var waitingIds=waiting.stream().map(EntryInput::instrumentId).filter(Objects::nonNull).collect(Collectors.toSet());
            var definitions=body.instruments()==null ? List.<InstrumentInput>of() : body.instruments().stream()
                .map(LedgerValidation::instrument).distinct().filter(i -> waitingIds.contains(i.id())).toList();
            var descriptions = definitions.stream().collect(Collectors.toMap(InstrumentInput::id,Function.identity(),(first,second)->first));
            var missing = waitingIds.stream().filter(id -> !catalog.aliases().containsKey(id)
                || catalog.newInstruments().containsKey(catalog.aliases().get(id))).map(id -> {
                    var i=descriptions.get(id);
                    return new PendingImports.Identifier(id,i==null ? null : i.isin(),i==null ? id : i.name());
                }).toList();
            pendingId=pending.stage(connection,portfolioId,new ImportInput(filename,body.source(),definitions,waiting),missing);
        }
        if (entries.isEmpty()) return new ImportResult(0,0,0,null,List.of(),waiting.size(),pendingId);
        Set<String> references = entries.stream().map(EntryInput::externalReference).collect(Collectors.toSet());
        Map<String, EntryInput> existing = repository.existingByReference(connection, portfolioId, body.source(), references)
            .values().stream().collect(Collectors.toMap(Entry::externalReference, Entry::input));
        Set<UUID> entryIds = entries.stream().map(EntryInput::existingEntryId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, EntryInput> existingIds = repository.existingById(connection, portfolioId, entryIds);
        ImportPlan plan = ImportPlan.compare(body.source(), existing, existingIds, entries);
        UUID batchId = commit ? UUID.randomUUID() : null;
        ImportResult result = new ImportResult(plan.entries().size(), plan.duplicates(), plan.conflicts(), batchId, plan.conflictReferences(),waiting.size(),pendingId);

        if (commit) {
            repository.insertBatch(connection, batchId, portfolioId, body.source(), filename, result);
            repository.insertImported(connection, portfolioId, body.source(), batchId, plan.entries());
        }
        return result;
    }

    private Catalog catalog(Connection connection, Source source, List<EntryInput> entries, List<InstrumentInput> instruments) throws SQLException {
        Map<String, InstrumentInput> declared = new LinkedHashMap<>();
        Set<String> ids = new LinkedHashSet<>();
        Set<String> isins = new LinkedHashSet<>();
        for (InstrumentInput unvalidated : instruments) {
            InstrumentInput instrument = LedgerValidation.instrument(unvalidated);
            InstrumentInput previous = declared.putIfAbsent(instrument.id(), instrument);
            if (previous != null && !sameInstrument(previous, instrument)) {
                throw ApiProblem.badRequest("The import contains incompatible definitions of the same instrument ID.");
            }
            ids.add(instrument.id());
            if (instrument.isin() != null) {
                isins.add(instrument.isin());
            }
        }
        entries.stream().map(EntryInput::instrumentId).filter(Objects::nonNull).forEach(ids::add);
        Map<String, InstrumentInput> existing = repository.instruments(connection, ids, isins);
        Map<String, InstrumentInput> byIsin = existing.values().stream().filter(instrument -> instrument.isin() != null)
            .collect(Collectors.toMap(InstrumentInput::isin, Function.identity()));
        Map<String, String> aliases = new LinkedHashMap<>();
        existing.keySet().forEach(id -> aliases.put(id, id));
        Map<String, InstrumentInput> newInstruments = new LinkedHashMap<>();

        var brokerAliases = repository.brokerAliases(connection,source,ids);
        for (InstrumentInput instrument : declared.values()) {
            String mapped = brokerAliases.get(new LedgerRepository.BrokerKey(instrument.id(),instrument.name()));
            if (instrument.isin()==null && mapped!=null) {
                aliases.put(instrument.id(),mapped);
                continue;
            }
            InstrumentInput known = existing.get(instrument.id());
            if (instrument.isin() != null) known = byIsin.get(instrument.isin());
            else if (known!=null && !sameInstrument(known,instrument)) known=null;
            if (known == null) {
                newInstruments.put(instrument.id(), instrument);
                known = instrument;
            } else if (!sameInstrument(known, instrument)) {
                throw ApiProblem.conflict("The instrument ID or ISIN already belongs to an incompatible instrument.");
            }
            if (known.isin() != null) {
                byIsin.put(known.isin(), known);
            }
            aliases.put(instrument.id(), known.id());
        }
        for (String id : ids) {
            if (!declared.containsKey(id)) {
                String mapped = brokerAliases.get(new LedgerRepository.BrokerKey(id, id));
                if (mapped != null) aliases.put(id, mapped);
            }
        }
        return new Catalog(aliases, newInstruments);
    }

    @Transactional
    public ImportResult resume(String portfolioId, UUID id) {
        return repository.withConnection(c -> {
            requirePortfolio(c,portfolioId,true);
            var input = pending.load(c,portfolioId,id);
            var result = importBatch(c,portfolioId,input,false);
            if (result.pending()>0) throw ApiProblem.conflict("Die Instrumentenzuordnung ist noch offen.");
            result = importBatch(c,portfolioId,input,true);
            pending.remove(c,portfolioId,id);
            return result;
        });
    }

    private static boolean sameInstrument(InstrumentInput first, InstrumentInput second) {
        if (first.isin() != null || second.isin() != null) {
            // Catalog metadata may be more precise than a broker's broad asset class or settlement currency.
            return Objects.equals(first.isin(), second.isin());
        }
        return first.kind() == second.kind() && first.currency().equals(second.currency())
            && first.symbol().equalsIgnoreCase(second.symbol());
    }

    private Portfolio requirePortfolio(Connection connection, String id, boolean lock) throws SQLException {
        return repository.portfolio(connection, id, lock).orElseThrow(() -> ApiProblem.notFound("Portfolio not found."));
    }

    private static void checkPage(int limit, int offset) {
        if (limit < 1 || limit > 1000 || offset < 0) {
            throw ApiProblem.badRequest("Use a limit from 1 to 1000 and a non-negative offset.");
        }
    }

    private record Catalog(Map<String, String> aliases, Map<String, InstrumentInput> newInstruments) {
        EntryInput resolve(EntryInput entry) {
            if (entry.instrumentId() == null) {
                return entry;
            }
            String canonical = aliases.get(entry.instrumentId());
            if (canonical == null) {
                throw ApiProblem.badRequest("Transaction references an unknown instrument.");
            }
            if (canonical.equals(entry.instrumentId())) {
                return entry;
            }
            return new EntryInput(canonical, entry.date(), entry.timestamp(), entry.type(), entry.amount(),
                entry.fee(), entry.quantity(), entry.unitPrice(), entry.currency(), entry.externalReference(), entry.note(),
                entry.existingEntryId());
        }
    }
}
