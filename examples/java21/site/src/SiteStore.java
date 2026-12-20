package dev.lyn.compiled;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Thread-safe in-memory catalog, cart, and order store for Koto Tea & Craft (Java 21). */
public final class SiteStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    /** The products by SKU, in the order the shop shows them. */
    private static final SequencedMap<String, Product> CATALOG = new LinkedHashMap<>();
    /** How many of each SKU, in the order they were added. */
    private static final SequencedMap<String, Integer> CART = new LinkedHashMap<>();
    private static final List<Order> ORDERS = new ArrayList<>();
    private static final AtomicInteger ORDER_SEQ = new AtomicInteger(1000);

    static {
        reset();
    }

    private SiteStore() {}

    public static synchronized void reset() {
        CATALOG.clear();
        CART.clear();
        ORDERS.clear();
        ORDER_SEQ.set(1000);

        add(Product.of(
            "green-tea", "Shizuoka First-Flush Sencha", Category.TEA,
            "Shizuoka, Japan", "100g tin", 1450, "Spring Harvest", true, 28,
            "Vibrant steamed green tea with crisp umami and sweet meadow grass aroma.",
            """
            Harvested in early May along misty terraced hillsides near Mount Fuji. Lightly steamed for 35 \
            seconds to preserve emerald needles, clean sweetness, and a lingering marine finish.""",
            "Sweet snap pea, steamed spinach, yuzu zest",
            "4g per 180 ml at 75 C for 60 seconds (up to 3 infusions)",
            "#2f6f4e"
        ));
        add(Product.of(
            "uji-matcha", "Uji Ceremonial Matcha", Category.TEA,
            "Uji, Kyoto", "40g caddy", 2800, "Stone-Milled", true, 16,
            "Shade-grown tencha stone-milled to a silky jade powder for usucha.",
            """
            Shaded under reed screens for 24 days prior to hand-picking, then slow-ground on granite mills at 30 \
            grams per hour for vivid emerald crema and zero bitterness.""",
            "Cacao butter, sweet almond, fresh cream",
            "2g sifted into 70 ml water at 78 C; whisk vigorously in a W motion",
            "#3f7d47"
        ));
        add(Product.of(
            "black-tea", "Assam Estate Second-Flush", Category.TEA,
            "Upper Assam, India", "120g pouch", 1290, "Single Estate", false, 34,
            "Full-bodied golden-tip black tea with roasted malt and wildflower honey.",
            """
            Picked during the warm June second flush in the Brahmaputra valley. Rich amber liquor stands up \
            beautifully to morning brewing, plain or with a splash of oat milk.""",
            "Toasted malt, dried fig, dark caramel",
            "3g per 220 ml at 95 C for 3 to 4 minutes",
            "#8c4a27"
        ));
        add(Product.of(
            "alishan-oolong", "Alishan High-Mountain Oolong", Category.TEA,
            "Chiayi, Taiwan", "75g tin", 2150, "1,400m Elevation", false, 19,
            "Rolled high-elevation oolong glowing with gardenia, white peach, and butter.",
            """
            Cultivated above the cloud line where cool afternoon mist concentrates leaf aromatics. Lightly \
            oxidized to 18% and gently charcoal-rested for a luminous golden cup.""",
            "White orchid, nectarine, sweet cream",
            "5g per 150 ml gaiwan at 90 C; 45s first steep, +15s thereafter",
            "#9a7b2c"
        ));
        add(Product.of(
            "teapot", "Tokoname Clay Kyusu Teapot", Category.CERAMICS,
            "Aichi, Japan", "280 ml", 5400, "Hand-Thrown", true, 9,
            "Unglazed iron-rich shudei clay teapot with built-in fine ceramic mesh.",
            """
            Wheel-thrown by a fourth-generation Tokoname potter. Mineral-dense clay naturally softens \
            astringency in steamed green teas, while the ergonomic side handle offers effortless pours.""",
            "Matte terracotta finish, precision dripless spout",
            "Rinse with warm water only; never use soap on unglazed clay",
            "#a8553a"
        ));
        add(Product.of(
            "mug", "Shino Glaze Stoneware Mug", Category.CERAMICS,
            "Mino, Japan", "340 ml", 2400, "Kiln Batch", true, 22,
            "Thick-walled stoneware mug with warm cream Shino crackle glaze.",
            """
            Reduction-fired to bring out subtle iron-fleck warmth along the rim. Designed with a balanced foot \
            ring and rounded lip that keeps tea warm from first sip to last.""",
            "Warm ivory crackle, toasted iron rim",
            "Dishwasher safe; hand-wash recommended to preserve patina",
            "#8d7b68"
        ));
        add(Product.of(
            "kettle", "Nambu Cast-Iron Tetsubin", Category.CERAMICS,
            "Morioka, Japan", "800 ml", 7800, "Heirloom", false, 6,
            "Sand-cast iron kettle with hobnail arare texture and enamel-lined interior.",
            """
            Crafted in traditional sand molds in Iwate Prefecture. Exceptional thermal mass holds boiling water \
            steady for oolongs and black teas across long table sessions.""",
            "Deep charcoal ironwork, folding wrought handle",
            "Dry thoroughly with residual heat after each use",
            "#374151"
        ));
        add(Product.of(
            "chasen", "Takayama 100-Prong Bamboo Whisk", Category.TOOLS,
            "Nara, Japan", "100 tines", 1950, "Hand-Carved", false, 25,
            "Single-piece golden bamboo chasen carved to whip fine matcha microfoam.",
            """
            Split and curled by hand from seasoned three-year-old bamboo in Takayama. High prong density rapidly \
            aerates ceremonial matcha into a smooth, velvety suspension.""",
            "Golden aged bamboo, cotton thread binding",
            "Soak tips in warm water 30 seconds before whisking; air-dry upright",
            "#78623d"
        ));
    }

    private static void add(Product product) {
        CATALOG.put(product.sku(), product);
    }

    public static String formatCents(int cents) {
        return String.format(Locale.US, "$%.2f", cents / 100.0);
    }

    public static String orEmpty(String v) {
        return Objects.requireNonNullElse(v, "");
    }

    public static synchronized List<Product> products() {
        return List.copyOf(CATALOG.values());
    }

    public static synchronized List<Product> featuredProducts() {
        return CATALOG.values().stream().filter(Product::featured).toList();
    }

    /** The product, or null when there is none with this SKU. */
    public static synchronized Product findProduct(String sku) {
        return sku == null ? null : CATALOG.get(sku.trim());
    }

    /** Three other products: the ones of the same category first. */
    public static synchronized List<Product> relatedProducts(String sku) {
        var product = findProduct(sku);
        var category = product == null ? "" : product.category();
        var others = CATALOG.values().stream()
            .filter(p -> !p.sku().equals(sku))
            .collect(Collectors.partitioningBy(p -> p.category().equals(category)));
        return Stream.concat(others.get(true).stream(), others.get(false).stream()).limit(3).toList();
    }

    public static synchronized List<CartLine> cartItems() {
        return CART.entrySet().stream()
            .map(line -> CartLine.of(CATALOG.get(line.getKey()), line.getValue()))
            .toList();
    }

    public static synchronized List<CartLine> addToCart(String sku, int qty) {
        if (findProduct(sku) == null) {
            throw new IllegalArgumentException("Unknown product SKU: " + sku);
        }
        var added = Math.clamp(qty, 1, 20);
        CART.merge(sku.trim(), added, (current, more) -> Math.min(99, current + more));
        return cartItems();
    }

    public static synchronized List<CartLine> setCartQty(String sku, int qty) {
        if (findProduct(sku) != null) {
            CART.compute(sku.trim(), (key, current) -> qty <= 0 ? null : Integer.valueOf(Math.min(99, qty)));
        }
        return cartItems();
    }

    public static synchronized List<CartLine> removeFromCart(String sku) {
        if (sku != null) CART.remove(sku.trim());
        return cartItems();
    }

    public static synchronized Order checkout(String customerName, String email, String note) {
        var items = cartItems();
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Your cart is empty. Add a tea or ceramic piece first.");
        }
        var cleanName = orEmpty(customerName).trim();
        var cleanEmail = orEmpty(email).trim();
        if (cleanName.length() < 2) {
            throw new IllegalArgumentException("Please enter your full name (at least 2 characters).");
        }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            throw new IllegalArgumentException("Please enter a valid email address for your receipt.");
        }
        var totals = CartTotals.of(items);
        var shipping = totals.shippingCents();
        var order = new Order(
            "KOTO-" + ORDER_SEQ.incrementAndGet(),
            cleanName,
            cleanEmail,
            orEmpty(note).trim(),
            totals.count(),
            formatCents(totals.subtotalCents()),
            shipping == 0 ? "Free" : formatCents(shipping),
            formatCents(totals.subtotalCents() + shipping),
            TS_FMT.format(Instant.now())
        );
        ORDERS.add(order);
        CART.clear();
        return order;
    }

    public static synchronized ShopStats stats() {
        var totals = CartTotals.of(cartItems());
        return new ShopStats(CATALOG.size(), totals.count(), formatCents(totals.subtotalCents()), ORDERS.size());
    }
}
