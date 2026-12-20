package dev.lyn.compiled;

/** A product in the cart, with how many of it and what they cost together. */
public record CartLine(
    String sku, String name, String category, String categoryLabel, String weight,
    int priceCents, String priceFormatted, int qty, int lineCents, String lineFormatted
) {
    static CartLine of(Product product, int qty) {
        var lineCents = product.priceCents() * qty;
        return new CartLine(
            product.sku(), product.name(), product.category(), product.categoryLabel(), product.weight(),
            product.priceCents(), product.priceFormatted(), qty, lineCents, SiteStore.formatCents(lineCents)
        );
    }
}
