package de.stockify.marketdata;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

public final class MarketModels {
    private MarketModels() {
    }

    public enum InstrumentKind {
        STOCK, ETF, BOND_ETF, FUND, ETC, CRYPTO
    }

    public record InstrumentInput(
            String id, String isin, String symbol, String name, InstrumentKind kind,
            String currency, String sector, String country
    ) {
    }

    public record Instrument(
            String id,
            @Schema(nullable = true) String isin,
            String symbol,
            String name,
            InstrumentKind kind,
            String currency,
            @Schema(nullable = true) String sector,
            @Schema(nullable = true) String country,
            Instant createdAt,
            @Schema(nullable = true) String description,
            @Schema(nullable = true) BigDecimal peTtm,
            @Schema(nullable = true) BigDecimal close,
            @Schema(nullable = true) LocalDate quoteDate,
            @Schema(nullable = true) String quoteCurrency,
            @Schema(nullable = true) String quoteSource) {
    }

    public record PriceInput(
            LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal volume,
            @JsonDeserialize(using = PriceTimestampDeserializer.class) OffsetDateTime recordedAt, BigDecimal adjustedClose
    ) {
        public PriceInput(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal volume) {
            this(date, open, high, low, close, volume, null, null);
        }
        public PriceInput(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                          BigDecimal volume, OffsetDateTime recordedAt) {
            this(date,open,high,low,close,volume,recordedAt,null);
        }
    }

    public record PriceBatchInput(String source, String currency, List<PriceInput> prices) {
    }

    public record Price(
            String instrumentId,
            LocalDate date,
            String source,
            String currency,
            @Schema(nullable = true) String open,
            @Schema(nullable = true) String high,
            @Schema(nullable = true) String low,
            String close,
            @Schema(nullable = true) String volume,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant recordedAt) {
    }

    public record PriceBatchResult(int upserted) {
    }

    public enum FiscalPeriod {
        FY, Q1, Q2, Q3, Q4
    }

    public record FundamentalsInput(
            LocalDate periodEnd, int fiscalYear, FiscalPeriod fiscalPeriod, String currency,
            BigDecimal revenue, BigDecimal operatingIncome, BigDecimal netIncome, BigDecimal eps, BigDecimal pe,
            BigDecimal totalAssets, BigDecimal freeCashFlow, LocalDate publishedOn, BigDecimal bookValuePerShare, BigDecimal dividendPerShare,
            BigDecimal revenueGrowth, BigDecimal operatingMargin, BigDecimal netMargin,
            BigDecimal freeCashFlowMargin, BigDecimal priceBook, BigDecimal dividendYield, String documentRefs, LocalDate periodStart
    ) {
        public FundamentalsInput(LocalDate periodEnd, int fiscalYear, FiscalPeriod fiscalPeriod, String currency,
                                 BigDecimal revenue, BigDecimal operatingIncome, BigDecimal netIncome, BigDecimal eps,
                                 BigDecimal pe, BigDecimal totalAssets, BigDecimal freeCashFlow) {
            this(periodEnd,fiscalYear,fiscalPeriod,currency,revenue,operatingIncome,netIncome,eps,pe,totalAssets,freeCashFlow,null,null,null,
                    null,null,null,null,null,null,null,null);
        }
    }

    public enum ReportScope { COMPANY, SHARE }

    public record FundamentalsBatchInput(String source, List<FundamentalsInput> periods, ReportScope scope, Long expectedRevision) {
        public FundamentalsBatchInput(String source, List<FundamentalsInput> periods) {
            this(source, periods, null, null);
        }
    }

    public record Fundamentals(
            String instrumentId, LocalDate periodEnd, int fiscalYear, FiscalPeriod fiscalPeriod, String source, String currency,
            String revenue, String operatingIncome, String netIncome, String eps, String pe, String totalAssets, String freeCashFlow, LocalDate publishedOn, String yearEndPe,
            String bookValuePerShare, String dividendPerShare, String periodEndClose,
            String revenueGrowth, String operatingMargin, String netMargin,
            String freeCashFlowMargin, String priceBook, String dividendYield,
            String companyRevision, String shareRevision, boolean corrected, LocalDate companyPublishedOn, LocalDate sharePublishedOn
    ) {
    }

    public record FundamentalsBatchResult(int upserted) {
    }

    public record Page<T>(List<T> items, long total, int offset, int limit) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
