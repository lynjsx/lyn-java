package dev.lyn.compiled;

/** A product as the pages show it. Lyn sends a record to the browser as an object with these names, in this order. */
public record Product(
    String sku, String name, String category, String categoryLabel, String origin, String weight,
    int priceCents, String priceFormatted, String badge, boolean featured, int stock,
    String shortDesc, String about, String tastingNotes, String brewingGuide, String accentColor
) {
    static Product of(
        String sku, String name, Category category, String origin, String weight,
        int priceCents, String badge, boolean featured, int stock,
        String shortDesc, String about, String tastingNotes, String brewingGuide, String accentColor
    ) {
        return new Product(
            sku, name, category.key, category.label, origin, weight,
            priceCents, SiteStore.formatCents(priceCents), badge, featured, stock,
            shortDesc, about, tastingNotes, brewingGuide, accentColor
        );
    }
}
