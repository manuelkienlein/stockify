package de.stockify.pricealert;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

@ApplicationScoped
class PriceAlertWorker {
    private static final Logger LOG = Logger.getLogger(PriceAlertWorker.class);

    @Inject PriceAlertService alerts;

    @Scheduled(every = "15s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void checkPrices() {
        for (var series : alerts.due()) {
            try {
                alerts.check(series);
            } catch (RuntimeException error) {
                LOG.errorf(error, "Cannot check alerts for %s in %s", series.instrumentId(), series.currency());
            }
        }
    }
}
