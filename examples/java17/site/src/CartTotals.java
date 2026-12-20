package dev.lyn.compiled;

import java.util.List;

/** What a cart adds up to. */
record CartTotals(int count, int subtotalCents) {
    private static final int FREE_SHIPPING_FROM = 4500;
    private static final int SHIPPING_CENTS = 600;

    static CartTotals of(List<CartLine> lines) {
        return new CartTotals(
            lines.stream().mapToInt(CartLine::qty).sum(),
            lines.stream().mapToInt(CartLine::lineCents).sum()
        );
    }

    int shippingCents() {
        return subtotalCents >= FREE_SHIPPING_FROM ? 0 : SHIPPING_CENTS;
    }
}
