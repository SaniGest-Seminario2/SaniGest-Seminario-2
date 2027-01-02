package com.sanigest.contract.audit.event;

import java.math.BigDecimal;
import java.util.List;

/**
 * Text of a line of a document: {@code Office chair | 10 x 5000.00 | =5500.00 | -5% | +18% | L-204}. Product, quantity and price,
 * the price it had before changing it by hand, discount, ITBIS, and lot and serials, without words to translate. What the line does not have is left out.
 */
public final class LineDescription {

    private final StringBuilder text;

    /** @param name of the product, or what the line says if it has none */
    public LineDescription(String name) {
        text = new StringBuilder(name);
    }

    public LineDescription quantity(BigDecimal quantity) {
        return add(toPlainText(quantity));
    }

    public LineDescription quantity(BigDecimal quantity, BigDecimal unitPrice) {
        return add(toPlainText(quantity) + " x " + unitPrice.toPlainString());
    }

    /** @param price the one the line would have had; {@code null} if nobody changed it by hand */
    public LineDescription originalPrice(BigDecimal price) {
        return price == null ? this : add("=" + price.toPlainString());
    }

    public LineDescription discount(BigDecimal percent) {
        return percent.signum() == 0 ? this : add("-" + toPlainText(percent) + "%");
    }

    /** @param percent {@code null} if the line is exempt */
    public LineDescription itbis(BigDecimal percent) {
        return percent == null ? this : add("+" + toPlainText(percent) + "%");
    }

    /** @param lot {@code null} or empty if the line does not say it */
    public LineDescription lot(String lot) {
        return lot == null || lot.isEmpty() ? this : add(lot);
    }

    public LineDescription serials(List<String> serials) {
        return serials.isEmpty() ? this : add(String.join(", ", serials));
    }

    @Override
    public String toString() {
        return text.toString();
    }

    private LineDescription add(String part) {
        text.append(" | ").append(part);
        return this;
    }

    /** The same before saving it and after reading it, when the database adds decimals. */
    private static String toPlainText(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }
}
