package de.stockify.portfolio;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

public final class PortfolioViews {
    private PortfolioViews() {}

    public record Summary(
            String portfolioId,
            String currency,
            LocalDate asOf,
            BigDecimal cash,
            @Schema(nullable = true) BigDecimal marketValue,
            @Schema(nullable = true) BigDecimal totalValue,
            BigDecimal netContributions,
            BigDecimal realizedProfit,
            @Schema(nullable = true) BigDecimal unrealizedProfit,
            BigDecimal dividends,
            BigDecimal interest,
            BigDecimal taxPaid,
            BigDecimal taxRefunded,
            BigDecimal fees,
            boolean valuationComplete,
            boolean realizedProfitComplete,
            List<Position> positions,
            List<AssetResult> assetResults,
            List<RealizedTrade> realizedTrades,
            List<Warning> warnings) {}

    public record Position(
            String instrumentId,
            String symbol,
            String name,
            String kind,
            BigDecimal quantity,
            @Schema(nullable = true) BigDecimal costBasis,
            @Schema(nullable = true) BigDecimal marketValue,
            BigDecimal realizedProfit,
            @Schema(nullable = true) BigDecimal unrealizedProfit,
            boolean basisComplete,
            @Schema(nullable = true) Valuation valuation) {}

    public record AssetResult(
            String instrumentId,
            BigDecimal quantity,
            BigDecimal realizedProfit,
            @Schema(nullable = true) BigDecimal unrealizedProfit,
            BigDecimal dividends,
            BigDecimal interest,
            BigDecimal taxPaid,
            BigDecimal taxRefunded,
            BigDecimal fees,
            BigDecimal tradeFees,
            BigDecimal buyCosts,
            BigDecimal soldProceeds,
            @Schema(nullable = true) BigDecimal totalProfit,
            boolean basisComplete,
            List<OpenLot> openLots) {}

    public record OpenLot(
            LocalDate date,
            BigDecimal quantity,
            BigDecimal unitCost,
            @Schema(nullable = true) BigDecimal unrealizedProfit,
            @Schema(nullable = true) BigDecimal returnPct) {}

    public record FxConversion(String currency, BigDecimal originalPrice, BigDecimal eurPerUnit,
                               LocalDate rateDate, String source) {}

    public record Valuation(
            BigDecimal price,
            LocalDate date,
            @Schema(enumeration = {"MARKET", "TRADE"}) String kind,
            String source,
            boolean splitAdjusted,
            @Schema(nullable = true) FxConversion fx) {
        Valuation(BigDecimal price, LocalDate date, String kind, String source, boolean splitAdjusted) {
            this(price, date, kind, source, splitAdjusted, null);
        }
    }

    public record Warning(
            String code,
            @Schema(nullable = true) UUID transactionId,
            @Schema(nullable = true) String instrumentId,
            LocalDate date,
            @Schema(nullable = true) BigDecimal quantity) {}

    public record RealizedTrade(
            UUID transactionId, String instrumentId, LocalDate date, BigDecimal quantity,
            BigDecimal proceeds, BigDecimal cost, BigDecimal profit) {}

    public record Totals(
            BigDecimal deposits, BigDecimal withdrawals, BigDecimal netContributions, BigDecimal netCashChange,
            BigDecimal realizedProfit, BigDecimal dividends, BigDecimal interest, BigDecimal taxPaid,
            BigDecimal taxRefunded, BigDecimal fees, int tradeCount, int transactionCount) {}

    public record Month(int month, Totals totals) {}

    public record AnnualReport(
            String portfolioId, String currency, int year, LocalDate through, boolean completeYear,
            BigDecimal openingCash, BigDecimal closingCash, Totals totals, boolean realizedProfitComplete,
            List<Month> months, List<RealizedTrade> realizedTrades, List<Warning> warnings) {}

    public record AnnualComparison(
            int year,
            LocalDate through,
            boolean completeYear,
            @Schema(nullable = true) BigDecimal closingValue,
            @Schema(nullable = true) BigDecimal change,
            @Schema(nullable = true) BigDecimal changePct,
            @Schema(nullable = true) BigDecimal returnPct,
            BigDecimal netContributions,
            BigDecimal taxPaid,
            BigDecimal taxRefunded,
            BigDecimal deposits,
            BigDecimal withdrawals,
            @Schema(nullable = true) BigDecimal priceProfit) {}

    public record HistoryPoint(
            LocalDate date,
            @Schema(nullable = true) BigDecimal value,
            BigDecimal cash,
            @Schema(nullable = true) BigDecimal marketValue,
            BigDecimal netContributions,
            BigDecimal dividends,
            BigDecimal interest,
            @Schema(nullable = true) BigDecimal returnPct,
            @Schema(nullable = true) BigDecimal drawdownPct,
            boolean complete) {}

    public record HistoryStatistics(
            @Schema(nullable = true) BigDecimal openingValue,
            @Schema(nullable = true) BigDecimal closingValue,
            int incompleteDays,
            @Schema(nullable = true) BigDecimal returnPct,
            BigDecimal netFlows,
            @Schema(nullable = true) BigDecimal maxDrawdown,
            @Schema(nullable = true) BigDecimal volatility,
            int volatilityMonths,
            @Schema(nullable = true) BigDecimal profit) {}

    public record History(LocalDate from, LocalDate to, List<HistoryPoint> points, List<Warning> warnings,
                          HistoryStatistics statistics) {}
}
