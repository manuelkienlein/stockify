package de.stockify.portfolio;

import de.stockify.shared.ApiProblem;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/api/v1/portfolios/{portfolioId}")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Portfolio analytics")
public class PortfolioReadResource {
    @Inject PortfolioRepository repository;

    @Inject de.stockify.auth.AccountContext account;
    @Inject de.stockify.catalog.ValuationRepository catalog;

    @GET @Path("/stock-comparison")
    public List<de.stockify.catalog.ValuationRepository.Comparison> compare(@PathParam("portfolioId") String portfolio,
            @QueryParam("from") String from,@QueryParam("to") String to,@QueryParam("source") String source,
            @QueryParam("adjusted") boolean adjusted) {
        return catalog.compare(account.ownerId(),portfolio,date(from,"from"),date(to,"to"),source,adjusted);
    }

    @GET
    @Path("/summary")
    @Operation(summary = "Calculate cash, FIFO results and the latest available position valuations")
    public PortfolioViews.Summary summary(@PathParam("portfolioId") String portfolioId, @QueryParam("asOf") String asOf) {
        LocalDate date = asOf == null ? today() : date(asOf, "asOf");
        var snapshot = repository.load(portfolioId, date, true);
        return PortfolioEngine.summarize(portfolioId, snapshot.currency(), date, snapshot.entries(), snapshot.prices());
    }

    @GET
    @Path("/history")
    @Operation(summary = "Calculate a daily portfolio history from stored EUR closing prices and ledger bookings",
            description = "The dates are inclusive. Quotes may carry forward for up to four calendar days. "
                    + "Missing valuations interrupt the period's return and drawdown series.")
    public PortfolioViews.History history(@PathParam("portfolioId") String portfolioId, @QueryParam("from") String from,
                                          @QueryParam("to") String to) {
        LocalDate start = date(from, "from");
        LocalDate end = date(to, "to");
        if (start.isAfter(end) || end.isAfter(start.plusYears(10)) || end.isAfter(today())) {
            throw ApiProblem.badRequest("History must cover an inclusive range of up to ten years ending by today.");
        }
        var snapshot = repository.history(portfolioId, start, end);
        return PortfolioHistory.calculate(start, end, snapshot.entries(), snapshot.quotes());
    }

    @GET
    @Path("/reports")
    @Operation(summary = "Compare yearly wealth, change, return, contributions and taxes before opening a detailed report")
    public List<PortfolioViews.AnnualComparison> annualComparison(@PathParam("portfolioId") String portfolioId) {
        LocalDate now = today();
        var snapshot = repository.annualHistory(portfolioId, now);
        return PortfolioAnnualComparison.calculate(now, snapshot.entries(), snapshot.quotes());
    }

    @GET
    @Path("/reports/{year}")
    @Operation(summary = "Aggregate a calendar year's booked flows and realized FIFO trades")
    public PortfolioViews.AnnualReport annualReport(@PathParam("portfolioId") String portfolioId, @PathParam("year") String value) {
        LocalDate now = today();
        if (!value.matches("\\d{4}")) throw ApiProblem.badRequest("The report year must have four digits.");
        int year = Integer.parseInt(value);
        if (year < 1900 || year > now.getYear()) throw ApiProblem.badRequest("The report year is outside the supported date range.");
        LocalDate end = year == now.getYear() ? now : LocalDate.of(year, 12, 31);

        var snapshot = repository.load(portfolioId, end, false);
        return PortfolioEngine.report(portfolioId, snapshot.currency(), year, end, snapshot.entries());
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static LocalDate date(String value, String label) {
        if (value == null) throw ApiProblem.badRequest(label + " is required.");
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1900 || date.getYear() > 2100) {
                throw ApiProblem.badRequest(label + " is outside the supported date range.");
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw ApiProblem.badRequest(label + " must be a date in YYYY-MM-DD format.");
        }
    }
}
