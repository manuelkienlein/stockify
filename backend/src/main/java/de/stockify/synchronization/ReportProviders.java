package de.stockify.synchronization;

import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@ApplicationScoped
class ReportProviders {
    private final Map<ProviderId, ReportProvider> providers = new EnumMap<>(ProviderId.class);

    @Inject
    ReportProviders(@All List<ReportProvider> available) {
        for (var provider : available) {
            if (providers.putIfAbsent(provider.source(), provider) != null) {
                throw new IllegalStateException("Duplicate report provider " + provider.source());
            }
        }
    }

    ReportProvider get(ProviderId source) {
        var provider = providers.get(source);
        if (provider == null) throw new IllegalStateException("Missing report provider " + source);
        return provider;
    }
}
