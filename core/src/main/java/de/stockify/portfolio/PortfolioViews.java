package de.stockify.portfolio;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PortfolioViews {
    private PortfolioViews() {}

    public record Summary(
            String portfolioId,
            String currency,
            LocalDate asOf,
            BigDecimal cash,
            BigDecimal marketValue,
            BigDecimal totalValue,
            BigDecimal netContributions,
            BigDecimal realizedProfit,
            BigDecimal unrealizedProfit,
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
            BigDecimal costBasis,
            BigDecimal marketValue,
            BigDecimal realizedProfit,
            BigDecimal unrealizedProfit,
            boolean basisComplete,
            Valuation valuation) {}

    public record AssetResult(
            String instrumentId,
            BigDecimal quantity,
            BigDecimal realizedProfit,
            BigDecimal unrealizedProfit,
            BigDecimal dividends,
            BigDecimal interest,
            BigDecimal taxPaid,
            BigDecimal taxRefunded,
            BigDecimal fees,
            BigDecimal tradeFees,
            BigDecimal buyCosts,
            BigDecimal soldProceeds,
            BigDecimal totalProfit,
            boolean basisComplete,
            List<OpenLot> openLots,
            List<SplitAdjustment> splits,
            Map<UUID, BigDecimal> dividendQuantities) {}

    public record SplitAdjustment(LocalDate date, BigDecimal beforeUnits, BigDecimal afterUnits,
                                  boolean inCatalog, UUID transactionId) {}

    public record OpenLot(
            LocalDate date,
            BigDecimal quantity,
            BigDecimal unitCost,
            BigDecimal unrealizedProfit,
            BigDecimal returnPct) {}

    public record FxConversion(String currency, BigDecimal originalPrice, BigDecimal exchangeRate,
                               LocalDate rateDate, String source) {}

    public record Valuation(
            BigDecimal price,
            LocalDate date,
            String kind,
            String source,
            boolean splitAdjusted,
            FxConversion fx) {
        Valuation(BigDecimal price, LocalDate date, String kind, String source, boolean splitAdjusted) {
            this(price, date, kind, source, splitAdjusted, null);
        }
    }

    public record Warning(
            String code,
            UUID transactionId,
            String instrumentId,
            LocalDate date,
            BigDecimal quantity) {}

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
            BigDecimal closingValue,
            BigDecimal change,
            BigDecimal changePct,
            BigDecimal returnPct,
            BigDecimal netContributions,
            BigDecimal taxPaid,
            BigDecimal taxRefunded,
            BigDecimal deposits,
            BigDecimal withdrawals,
            BigDecimal priceProfit,
            boolean staleFx,
            boolean staleMarketPrice) {}

    public record HistoryPoint(
            LocalDate date,
            BigDecimal value,
            BigDecimal cash,
            BigDecimal marketValue,
            BigDecimal netContributions,
            BigDecimal dividends,
            BigDecimal interest,
            BigDecimal returnPct,
            BigDecimal drawdownPct,
            boolean complete) {}

    public record HistoryStatistics(
            BigDecimal openingValue,
            BigDecimal closingValue,
            int incompleteDays,
            BigDecimal returnPct,
            BigDecimal netFlows,
            BigDecimal maxDrawdown,
            BigDecimal volatility,
            int volatilityMonths,
            BigDecimal profit) {}

    public record History(LocalDate from, LocalDate to, List<HistoryPoint> points, List<Warning> warnings,
                          HistoryStatistics statistics) {}
}
