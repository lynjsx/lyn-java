package dev.lyn.compiled;

import static dev.lyn.util.Java8.linkedMap;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Thread-safe in-memory catalog, cart, and order store for Koto Tea & Craft (Java 11). */
public final class SiteStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);
    private static final int FREE_SHIPPING_FROM = 4500;
    private static final int SHIPPING_CENTS = 600;

    /** The products by SKU, in the order the shop shows them. */
    private static final Map<String, Map<String, Object>> CATALOG = new LinkedHashMap<>();
    /** How many of each SKU, in the order they were added. */
    private static final Map<String, Integer> CART = new LinkedHashMap<>();
    private static final List<Map<String, Object>> ORDERS = new ArrayList<>();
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

        addProduct(
            "green-tea", "Shizuoka First-Flush Sencha", "tea", "Loose-Leaf Tea",
            "Shizuoka, Japan", "100g tin", 1450, "Spring Harvest", true, 28,
            "Vibrant steamed green tea with crisp umami and sweet meadow grass aroma.",
            "Harvested in early May along misty terraced hillsides near Mount Fuji. Lightly steamed for 35 seconds to preserve emerald needles, clean sweetness, and a lingering marine finish.",
            "Sweet snap pea, steamed spinach, yuzu zest",
            "4g per 180 ml at 75 C for 60 seconds (up to 3 infusions)",
            "#2f6f4e"
        );
        addProduct(
            "uji-matcha", "Uji Ceremonial Matcha", "tea", "Loose-Leaf Tea",
            "Uji, Kyoto", "40g caddy", 2800, "Stone-Milled", true, 16,
            "Shade-grown tencha stone-milled to a silky jade powder for usucha.",
            "Shaded under reed screens for 24 days prior to hand-picking, then slow-ground on granite mills at 30 grams per hour for vivid emerald crema and zero bitterness.",
            "Cacao butter, sweet almond, fresh cream",
            "2g sifted into 70 ml water at 78 C; whisk vigorously in a W motion",
            "#3f7d47"
        );
        addProduct(
            "black-tea", "Assam Estate Second-Flush", "tea", "Loose-Leaf Tea",
            "Upper Assam, India", "120g pouch", 1290, "Single Estate", false, 34,
            "Full-bodied golden-tip black tea with roasted malt and wildflower honey.",
            "Picked during the warm June second flush in the Brahmaputra valley. Rich amber liquor stands up beautifully to morning brewing, plain or with a splash of oat milk.",
            "Toasted malt, dried fig, dark caramel",
            "3g per 220 ml at 95 C for 3 to 4 minutes",
            "#8c4a27"
        );
        addProduct(
            "alishan-oolong", "Alishan High-Mountain Oolong", "tea", "Loose-Leaf Tea",
            "Chiayi, Taiwan", "75g tin", 2150, "1,400m Elevation", false, 19,
            "Rolled high-elevation oolong glowing with gardenia, white peach, and butter.",
            "Cultivated above the cloud line where cool afternoon mist concentrates leaf aromatics. Lightly oxidized to 18% and gently charcoal-rested for a luminous golden cup.",
            "White orchid, nectarine, sweet cream",
            "5g per 150 ml gaiwan at 90 C; 45s first steep, +15s thereafter",
            "#9a7b2c"
        );
        addProduct(
            "teapot", "Tokoname Clay Kyusu Teapot", "ceramics", "Ceramics",
            "Aichi, Japan", "280 ml", 5400, "Hand-Thrown", true, 9,
            "Unglazed iron-rich shudei clay teapot with built-in fine ceramic mesh.",
            "Wheel-thrown by a fourth-generation Tokoname potter. Mineral-dense clay naturally softens astringency in steamed green teas, while the ergonomic side handle offers effortless pours.",
            "Matte terracotta finish, precision dripless spout",
            "Rinse with warm water only; never use soap on unglazed clay",
            "#a8553a"
        );
        addProduct(
            "mug", "Shino Glaze Stoneware Mug", "ceramics", "Ceramics",
            "Mino, Japan", "340 ml", 2400, "Kiln Batch", true, 22,
            "Thick-walled stoneware mug with warm cream Shino crackle glaze.",
            "Reduction-fired to bring out subtle iron-fleck warmth along the rim. Designed with a balanced foot ring and rounded lip that keeps tea warm from first sip to last.",
            "Warm ivory crackle, toasted iron rim",
            "Dishwasher safe; hand-wash recommended to preserve patina",
            "#8d7b68"
        );
        addProduct(
            "kettle", "Nambu Cast-Iron Tetsubin", "ceramics", "Ceramics",
            "Morioka, Japan", "800 ml", 7800, "Heirloom", false, 6,
            "Sand-cast iron kettle with hobnail arare texture and enamel-lined interior.",
            "Crafted in traditional sand molds in Iwate Prefecture. Exceptional thermal mass holds boiling water steady for oolongs and black teas across long table sessions.",
            "Deep charcoal ironwork, folding wrought handle",
            "Dry thoroughly with residual heat after each use",
            "#374151"
        );
        addProduct(
            "chasen", "Takayama 100-Prong Bamboo Whisk", "tools", "Tea Tools",
            "Nara, Japan", "100 tines", 1950, "Hand-Carved", false, 25,
            "Single-piece golden bamboo chasen carved to whip fine matcha microfoam.",
            "Split and curled by hand from seasoned three-year-old bamboo in Takayama. High prong density rapidly aerates ceremonial matcha into a smooth, velvety suspension.",
            "Golden aged bamboo, cotton thread binding",
            "Soak tips in warm water 30 seconds before whisking; air-dry upright",
            "#78623d"
        );
    }

    private static void addProduct(
        String sku, String name, String category, String categoryLabel,
        String origin, String weight, int priceCents, String badge, boolean featured, int stock,
        String shortDesc, String about, String tastingNotes, String brewingGuide, String accentColor
    ) {
        CATALOG.put(sku, linkedMap(
            "sku", sku,
            "name", name,
            "category", category,
            "categoryLabel", categoryLabel,
            "origin", origin,
            "weight", weight,
            "priceCents", priceCents,
            "priceFormatted", formatCents(priceCents),
            "badge", badge,
            "featured", featured,
            "stock", stock,
            "shortDesc", shortDesc,
            "about", about,
            "tastingNotes", tastingNotes,
            "brewingGuide", brewingGuide,
            "accentColor", accentColor
        ));
    }

    public static String formatCents(int cents) {
        return String.format(Locale.US, "$%.2f", cents / 100.0);
    }

    public static String orEmpty(String v) {
        return Objects.requireNonNullElse(v, "");
    }

    private static List<Map<String, Object>> copies(Stream<Map<String, Object>> rows) {
        return rows.map(LinkedHashMap::new).collect(Collectors.toList());
    }

    public static synchronized List<Map<String, Object>> products() {
        return copies(CATALOG.values().stream());
    }

    public static synchronized List<Map<String, Object>> featuredProducts() {
        return copies(CATALOG.values().stream().filter(p -> Boolean.TRUE.equals(p.get("featured"))));
    }

    /** The product, or null when there is none with this SKU. */
    public static synchronized Map<String, Object> findProduct(String sku) {
        return lookUp(sku).<Map<String, Object>>map(LinkedHashMap::new).orElse(null);
    }

    private static Optional<Map<String, Object>> lookUp(String sku) {
        return Optional.ofNullable(sku).map(String::trim).map(CATALOG::get);
    }

    /** Three other products: the ones of the same category first. */
    public static synchronized List<Map<String, Object>> relatedProducts(String sku) {
        var category = lookUp(sku).map(p -> p.get("category")).orElse("");
        var others = CATALOG.values().stream()
            .filter(p -> !p.get("sku").equals(sku))
            .collect(Collectors.partitioningBy(p -> p.get("category").equals(category)));
        return copies(Stream.concat(others.get(true).stream(), others.get(false).stream()).limit(3));
    }

    public static synchronized List<Map<String, Object>> cartItems() {
        return CART.entrySet().stream()
            .map(line -> cartLine(CATALOG.get(line.getKey()), line.getValue()))
            .collect(Collectors.toList());
    }

    private static Map<String, Object> cartLine(Map<String, Object> product, int qty) {
        var priceCents = number(product, "priceCents");
        var lineCents = priceCents * qty;
        return linkedMap(
            "sku", product.get("sku"),
            "name", product.get("name"),
            "category", product.get("category"),
            "categoryLabel", product.get("categoryLabel"),
            "weight", product.get("weight"),
            "priceCents", priceCents,
            "priceFormatted", formatCents(priceCents),
            "qty", qty,
            "lineCents", lineCents,
            "lineFormatted", formatCents(lineCents)
        );
    }

    private static int number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).intValue();
    }

    private static int total(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToInt(row -> number(row, key)).sum();
    }

    public static synchronized List<Map<String, Object>> addToCart(String sku, int qty) {
        if (lookUp(sku).isEmpty()) {
            throw new IllegalArgumentException("Unknown product SKU: " + sku);
        }
        var added = Math.max(1, Math.min(20, qty));
        CART.merge(sku.trim(), added, (current, more) -> Math.min(99, current + more));
        return cartItems();
    }

    public static synchronized List<Map<String, Object>> setCartQty(String sku, int qty) {
        if (lookUp(sku).isPresent()) {
            CART.compute(sku.trim(), (key, current) -> qty <= 0 ? null : Integer.valueOf(Math.min(99, qty)));
        }
        return cartItems();
    }

    public static synchronized List<Map<String, Object>> removeFromCart(String sku) {
        if (sku != null) CART.remove(sku.trim());
        return cartItems();
    }

    public static synchronized Map<String, Object> checkout(String customerName, String email, String note) {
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
        var subtotal = total(items, "lineCents");
        var shipping = subtotal >= FREE_SHIPPING_FROM ? 0 : SHIPPING_CENTS;
        var order = linkedMap(
            "orderId", "KOTO-" + ORDER_SEQ.incrementAndGet(),
            "customerName", cleanName,
            "email", cleanEmail,
            "note", orEmpty(note).trim(),
            "itemCount", total(items, "qty"),
            "subtotalFormatted", formatCents(subtotal),
            "shippingFormatted", shipping == 0 ? "Free" : formatCents(shipping),
            "totalFormatted", formatCents(subtotal + shipping),
            "placedAt", TS_FMT.format(Instant.now())
        );
        ORDERS.add(order);
        CART.clear();
        return order;
    }

    public static synchronized Map<String, Object> stats() {
        var items = cartItems();
        return linkedMap(
            "products", CATALOG.size(),
            "cartCount", total(items, "qty"),
            "cartSubtotal", formatCents(total(items, "lineCents")),
            "ordersPlaced", ORDERS.size()
        );
    }
}
