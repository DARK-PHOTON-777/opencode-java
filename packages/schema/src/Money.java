package opencode.schema;

import effect4j.Schema;

/** Upstream {@code export * as Money from "./money.js"}. */
public final class Money {
    private Money() {}

    public static final Schema<Number> USD =
        Schema.finite().branded("Money.USD").annotate("identifier", "Money.USD");
    /** Upstream static {@code USD.zero}. */
    public static final Number USD_zero = 0L;

    public static final Schema<Number> USDPerMillionTokens =
        Schema.finite().branded("Money.USDPerMillionTokens").annotate("identifier", "Money.USDPerMillionTokens");
    /** Upstream static {@code USDPerMillionTokens.zero}. */
    public static final Number USDPerMillionTokens_zero = 0L;
}
