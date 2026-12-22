package de.stockify.synchronization;

import de.stockify.shared.ApiProblem;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Stable service keys. An empty selection pauses a schedule and can never mean "all". */
public record MarketDataSelection(boolean all, Dataset dataset, List<String> instruments,
                                  List<String> pairs, List<String> currencies) {
    public enum Dataset { ALL, CATALOG, PRICES, SPLITS, REPORTS, FX }
    private static final Pattern KEY = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]|crypto:[A-Z0-9][A-Z0-9.-]{0,15}");
    private static final Pattern PAIR = Pattern.compile("[A-Z]{3}/[A-Z]{3}");
    private static final Pattern CODE = Pattern.compile("[A-Z]{3}");

    static MarketDataSelection paused() {
        return new MarketDataSelection(false, Dataset.ALL, List.of(), List.of(), List.of());
    }

    boolean empty() {
        return !all && instruments.isEmpty() && pairs.isEmpty() && currencies.isEmpty();
    }

    // Fetch history just for new entries. Narrowing a subscription never starts a download.
    MarketDataSelection additionsSince(MarketDataSelection previous) {
        if (empty() || equals(previous)) return paused();
        if (dataset != previous.dataset || all) return this;
        if (previous.all) return paused();
        return new MarketDataSelection(false, dataset, added(instruments, previous.instruments),
                added(pairs, previous.pairs), added(currencies, previous.currencies));
    }

    private static List<String> added(List<String> values, List<String> previous) {
        var existing = new HashSet<>(previous);
        return values.stream().filter(value -> !existing.contains(value)).toList();
    }

    static MarketDataSelection validate(MarketDataSelection input, boolean schedule) {
        if (input == null || input.dataset == null) throw ApiProblem.badRequest("Datenart fehlt.");
        var s = new MarketDataSelection(input.all, input.dataset, keys(input.instruments, KEY),
                keys(input.pairs, PAIR), keys(input.currencies, CODE));
        int size = s.instruments.size() + s.pairs.size() + s.currencies.size();
        if (size > 30000 || s.all && size != 0 || !schedule && s.empty()
                || s.pairs.stream().anyMatch(pair -> pair.substring(0, 3).equals(pair.substring(4))))
            throw ApiProblem.badRequest("Wähle alle Daten oder bis zu 30.000 einzelne Einträge.");
        boolean compatible = switch (s.dataset) {
            case ALL -> true;
            case CATALOG -> s.pairs.isEmpty();
            case FX -> s.instruments.isEmpty() && s.currencies.isEmpty();
            default -> s.pairs.isEmpty() && s.currencies.isEmpty();
        };
        if (!compatible) throw ApiProblem.badRequest("Auswahl passt nicht zur Datenart.");
        return s;
    }

    private static List<String> keys(List<String> values, Pattern format) {
        if (values == null || values.stream().anyMatch(v -> v == null || !format.matcher(v).matches()))
            throw ApiProblem.badRequest("Ungültige Kennung in der Market-Data-Auswahl.");
        return values.stream().distinct().sorted().toList();
    }
}
