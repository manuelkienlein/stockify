package de.stockify.ledger;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static de.stockify.ledger.LedgerModels.*;

record ImportPlan(List<EntryInput> entries, int duplicates, int conflicts, List<String> conflictReferences,
                  List<ImportConflict> differences) {
    static ImportPlan compare(Source source, Map<String, EntryInput> existing, Map<UUID, EntryInput> existingIds,
                              List<EntryInput> incoming) {
        Map<String, EntryInput> seenReferences = new HashMap<>(existing);
        Map<UUID, EntryInput> seenIds = new HashMap<>(existingIds);
        List<ImportConflict> differences = new ArrayList<>();
        Set<String> conflicted = new LinkedHashSet<>();
        Set<UUID> conflictedIds = new HashSet<>();
        for (int index = 0; index < incoming.size(); index++) {
            EntryInput entry = incoming.get(index);
            String reference = entry.externalReference();
            UUID existingId = entry.existingEntryId();
            EntryInput byReference = seenReferences.putIfAbsent(reference, entry);
            EntryInput byId = existingId == null ? null : seenIds.putIfAbsent(existingId, entry);
            boolean referenceConflict = byReference != null && !sameFinancialEntry(byReference, entry);
            boolean identityConflict = byId != null && !sameExportedEntry(byId, entry);
            if (referenceConflict || identityConflict) {
                differences.add(new ImportConflict(index, identityConflict ? byId : byReference, entry));
                conflicted.add(group(source, reference));
                if (existingId != null) {
                    conflictedIds.add(existingId);
                }
            }
        }
        for (EntryInput entry : incoming) {
            if (conflictedIds.contains(entry.existingEntryId())) {
                conflicted.add(group(source, entry.externalReference()));
            }
        }

        List<EntryInput> additions = new ArrayList<>();
        Set<String> appliedReferences = new HashSet<>(existing.keySet());
        Set<UUID> appliedIds = new HashSet<>(existingIds.keySet());
        int duplicates = 0;
        int conflicts = 0;
        for (EntryInput entry : incoming) {
            String reference = entry.externalReference();
            if (conflicted.contains(group(source, reference))) {
                conflicts++;
            } else {
                boolean knownReference = !appliedReferences.add(reference);
                UUID existingId = entry.existingEntryId();
                boolean knownId = existingId != null && !appliedIds.add(existingId);
                if (knownReference || knownId) {
                    duplicates++;
                } else {
                    additions.add(entry);
                }
            }
        }
        return new ImportPlan(List.copyOf(additions), duplicates, conflicts, List.copyOf(conflicted), List.copyOf(differences));
    }

    private static boolean sameExportedEntry(EntryInput stored, EntryInput incoming) {
        String storedReference = stored.externalReference() == null
            ? LedgerValidation.exportedEntryReference(incoming.existingEntryId())
            : stored.externalReference();
        return storedReference.equals(incoming.externalReference()) && sameFinancialEntry(stored, incoming);
    }

    static boolean sameFinancialEntry(EntryInput stored, EntryInput incoming) {
        return Objects.equals(stored.instrumentId(), incoming.instrumentId())
            && stored.date().equals(incoming.date()) && Objects.equals(stored.timestamp(), incoming.timestamp())
            && stored.type() == incoming.type() && stored.currency().equals(incoming.currency())
            && equalDecimal(stored.amount(), incoming.amount()) && equalDecimal(stored.fee(), incoming.fee())
            && equalDecimal(stored.quantity(), incoming.quantity()) && equalDecimal(stored.unitPrice(), incoming.unitPrice());
    }

    static boolean sameSettlement(Settlement a, Settlement b) {
        if (a == null || b == null) return a == b;
        return a.currency().equals(b.currency()) && equalDecimal(a.amount(),b.amount())
                && equalDecimal(a.fee(),b.fee()) && equalDecimal(a.unitPrice(),b.unitPrice())
                && equalDecimal(a.exchangeRate(),b.exchangeRate());
    }

    private static boolean equalDecimal(BigDecimal first, BigDecimal second) {
        if (first == null || second == null) {
            return first == second;
        }
        return first.compareTo(second) == 0;
    }

    static String group(Source source, String reference) {
        if ((source == Source.TRADE_REPUBLIC || reference.startsWith("tr:")) && reference.endsWith(":tax")) {
            return reference.substring(0, reference.length() - 4);
        }
        return reference;
    }
}
