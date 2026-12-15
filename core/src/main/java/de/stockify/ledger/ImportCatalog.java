package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import de.stockify.shared.ApiProblem;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static de.stockify.marketdata.MarketModels.InstrumentKind.CRYPTO;
import static de.stockify.ledger.LedgerModels.EntryInput;
import static de.stockify.ledger.LedgerModels.Source;

record ImportCatalog(Map<String, String> aliases, Set<String> unresolved) {
    static ImportCatalog load(LedgerRepository repository, Connection connection, Source source,
                              List<EntryInput> entries, List<InstrumentInput> instruments) throws SQLException {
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
        var coins = declared.values().stream().filter(ImportCatalog::isCoin)
                .map(item -> item.symbol().toUpperCase(Locale.ROOT)).toList();
        Map<String, InstrumentInput> existing = repository.instruments(connection, ids, isins, coins);
        var byCoin = existing.values().stream().filter(ImportCatalog::isCoin)
                .collect(Collectors.groupingBy(item -> item.symbol().toUpperCase(Locale.ROOT)));
        Map<String, InstrumentInput> byIsin = existing.values().stream().filter(instrument -> instrument.isin() != null)
            .collect(Collectors.toMap(InstrumentInput::isin, Function.identity()));
        Map<String, String> aliases = new LinkedHashMap<>();
        existing.keySet().forEach(id -> aliases.put(id, id));
        Set<String> unresolved = new LinkedHashSet<>();

        var brokerAliases = repository.brokerAliases(connection, source, ids);
        for (InstrumentInput instrument : declared.values()) {
            String mapped = brokerAliases.get(new LedgerRepository.BrokerKey(instrument.id(), instrument.name()));
            if (instrument.isin() == null && mapped != null) {
                aliases.put(instrument.id(), mapped);
                continue;
            }
            InstrumentInput known = match(instrument, existing.get(instrument.id()), byIsin);
            if (known == null && isCoin(instrument)) {
                var candidates = byCoin.getOrDefault(instrument.symbol().toUpperCase(Locale.ROOT), List.of());
                if (candidates.size() == 1) known = candidates.getFirst();
            }
            if (known == null) {
                unresolved.add(instrument.id());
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
        return new ImportCatalog(Map.copyOf(aliases), Set.copyOf(unresolved));
    }

    static InstrumentInput match(InstrumentInput declared, InstrumentInput byId, Map<String, InstrumentInput> byIsin) {
        if (declared.isin() == null) {
            return byId != null && sameInstrument(byId, declared) ? byId : null;
        }
        if (byId != null && byId.isin() != null && !declared.isin().equals(byId.isin())) {
            throw ApiProblem.conflict("The instrument ID and ISIN identify different instruments.");
        }
        return byIsin.get(declared.isin());
    }

    boolean requiresMapping(String id) {
        if (id == null) return false;
        String canonical = aliases.get(id);
        return canonical == null || unresolved.contains(canonical);
    }

    private static boolean isCoin(InstrumentInput item) {
        return item.kind() == CRYPTO && item.isin() == null;
    }

    private static boolean sameInstrument(InstrumentInput first, InstrumentInput second) {
        if (first.isin() != null || second.isin() != null) {
            // Catalog metadata may be more precise than a broker's broad asset class or settlement currency.
            return Objects.equals(first.isin(), second.isin());
        }
        return first.kind() == second.kind() && (isCoin(first) || first.currency().equals(second.currency()))
            && first.symbol().equalsIgnoreCase(second.symbol());
    }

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
