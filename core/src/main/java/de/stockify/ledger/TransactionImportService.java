package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class TransactionImportService {
    private static final int MAX_IMPORT_ENTRIES = 20_000;
    private static final int MAX_IMPORT_INSTRUMENTS = 2_000;

    private final LedgerRepository repository;
    private final ImportBatchRepository batches;
    private final PendingImports pending;
    private final LedgerService ledger;

    @Inject
    TransactionImportService(LedgerRepository repository, ImportBatchRepository batches,
                             PendingImports pending, LedgerService ledger) {
        this.repository = repository;
        this.batches = batches;
        this.pending = pending;
        this.ledger = ledger;
    }

    @Transactional
    public UUID archiveUpload(String portfolioId, String filename, byte[] bytes) {
        return repository.withConnection(c -> {
            ledger.requirePortfolio(c, portfolioId, true);
            return batches.createBatch(c, portfolioId,Source.CSV,LedgerValidation.filename(filename), bytes);
        });
    }

    @Transactional
    public ImportResult preview(String portfolioId, ImportInput body) {
        return repository.withConnection(connection -> importBatch(connection, portfolioId, body, false, null));
    }

    @Transactional
    public ImportResult commit(String portfolioId, ImportInput body) {
        return repository.withConnection(connection -> importBatch(connection, portfolioId, body, true, null));
    }

    public ImportBatch batch(String portfolioId, UUID id) {
        return repository.withConnection(connection -> batches.batch(connection, portfolioId, id));
    }

    public List<ImportBatch> imports(String portfolioId, int limit, int offset) {
        LedgerService.checkPage(limit, offset);
        return repository.withConnection(connection -> {
            ledger.requirePortfolio(connection, portfolioId, false);
            return batches.batches(connection, portfolioId, limit, offset);
        });
    }

    private record Resume(UUID id, boolean allowPartial) {}

    private ImportResult importBatch(Connection connection, String portfolioId, ImportInput body, boolean commit, Resume resume) throws SQLException {
        Portfolio portfolio = ledger.requirePortfolio(connection, portfolioId, commit);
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
        ImportCatalog catalog = ImportCatalog.load(repository, connection, body.source(), normalizedEntries,
            body.instruments() == null ? List.of() : body.instruments());
        Set<String> unresolvedGroups = normalizedEntries.stream()
            .filter(row -> catalog.requiresMapping(row.instrumentId()))
            .map(row -> ImportPlan.group(body.source(), row.externalReference())).collect(Collectors.toSet());
        var waiting = new ArrayList<EntryInput>();
        var entries = new ArrayList<EntryInput>();
        // Preserve the request order even when pending groups are excluded from comparison.
        var inputIndices = new ArrayList<Integer>();
        for (int index = 0; index < normalizedEntries.size(); index++) {
            var entry = normalizedEntries.get(index);
            if (unresolvedGroups.contains(ImportPlan.group(body.source(), entry.externalReference()))) {
                waiting.add(entry);
            } else {
                entries.add(catalog.resolve(entry));
                inputIndices.add(index);
            }
        }
        // Decide on the same catalog snapshot used to partition the entries, before any write.
        if (resume != null && !waiting.isEmpty() && (!resume.allowPartial() || entries.isEmpty())) {
            throw ApiProblem.conflict("Die Instrumentenzuordnung ist noch offen.");
        }
        UUID batchId = resume == null ? null : resume.id();
        if (commit && batchId == null) {
            batchId = body.uploadId();
            if (batchId == null) batchId = batches.createBatch(connection, portfolioId, body.source(), filename, null);
            else batches.claimUpload(connection, portfolioId, batchId, filename);
        }
        UUID pendingId = null;
        if (commit && !waiting.isEmpty()) {
            stageWaiting(connection, batchId, body, filename, waiting, catalog);
            pendingId = batchId;
        }
        ImportPlan plan = compare(connection, portfolioId, body.source(), entries);
        var differences = plan.differences().stream()
            .map(d -> new ImportConflict(inputIndices.get(d.inputIndex()), d.previous(), d.incoming())).toList();
        ImportResult result = new ImportResult(plan.entries().size(), plan.duplicates(), plan.conflicts(),
            batchId, plan.conflictReferences(), differences, waiting.size(), pendingId);

        if (commit) {
            batches.finishBatch(connection, portfolioId, batchId, body.source(), result);
            repository.insertImported(connection, portfolioId, body.source(), batchId, plan.entries());
        }
        return result;
    }

    private void stageWaiting(Connection connection, UUID batchId, ImportInput body, String filename,
                              List<EntryInput> waiting, ImportCatalog catalog) throws SQLException {
        var waitingIds = waiting.stream().map(EntryInput::instrumentId)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        var definitions = body.instruments() == null ? List.<InstrumentInput>of() : body.instruments().stream()
            .map(LedgerValidation::instrument).distinct().filter(i -> waitingIds.contains(i.id())).toList();
        var byId = definitions.stream().collect(Collectors.toMap(
            InstrumentInput::id, Function.identity(), (first, second) -> first));
        var missing = waitingIds.stream().filter(catalog::requiresMapping).map(id -> {
            var instrument = byId.get(id);
            return new PendingImports.Identifier(id, instrument == null ? null : instrument.isin(),
                instrument == null ? id : instrument.name());
        }).toList();
        pending.stage(connection, batchId, new ImportInput(filename, body.source(), definitions, waiting), missing);
    }

    private ImportPlan compare(Connection connection, String portfolioId, Source source, List<EntryInput> entries)
            throws SQLException {
        Set<String> references = entries.stream().map(EntryInput::externalReference).collect(Collectors.toSet());
        Map<String, EntryInput> existing = repository.existingByReference(connection, portfolioId, source, references)
            .values().stream().collect(Collectors.toMap(Entry::externalReference, Entry::input));
        Set<UUID> entryIds = entries.stream().map(EntryInput::existingEntryId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, EntryInput> existingIds = repository.existingById(connection, portfolioId, entryIds);
        if (entries.stream().anyMatch(row -> row.type() == BookingType.SPLIT)) {
            includeAppliedSplits(existing, entries, repository.splits(connection, portfolioId));
        }
        return ImportPlan.compare(source, existing, existingIds, entries);
    }

    // Later broker files may describe a split already booked from the shared catalog.
    private static void includeAppliedSplits(Map<String, EntryInput> existing, List<EntryInput> entries,
                                             List<Split> splits) {
        record SplitKey(String instrumentId, java.time.LocalDate date) {}
        var applied = splits.stream().filter(split -> split.state().equals("APPLIED"))
            .collect(Collectors.toMap(split -> new SplitKey(split.instrumentId(), split.exDate()),
                Function.identity(), (first, second) -> first));
        for (var row : entries) {
            if (row.type() != BookingType.SPLIT) continue;
            var split = applied.get(new SplitKey(row.instrumentId(), row.date()));
            if (split == null) continue;
            var delta = new BigDecimal(split.afterUnits()).subtract(new BigDecimal(split.beforeUnits()));
            existing.putIfAbsent(row.externalReference(), new EntryInput(row.instrumentId(), row.date(), row.timestamp(),
                row.type(), BigDecimal.ZERO, BigDecimal.ZERO, delta, null, row.currency(), row.externalReference(), null));
        }
    }

    @Transactional
    public ImportResult resume(String portfolioId, UUID id, boolean allowPartial) {
        return repository.withConnection(c -> {
            ledger.requirePortfolio(c, portfolioId, true);
            var input = pending.load(c, portfolioId, id);
            return importBatch(c, portfolioId, input, true, new Resume(id, allowPartial));
        });
    }
}
