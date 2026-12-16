package dev.lyn.compiled;

import dev.lyn.util.Java8;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory catalog, cart, and order store for Koto Tea & Craft (Java 8+ compatible). */
public final class SiteStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);
    private static final List<Map<String, Object>> CATALOG = new ArrayList<>();
    private static final Map<String, Map<String, Object>> BY_SKU = new LinkedHashMap<>();
    private static final Map<String, Integer> CART = new LinkedHashMap<>();
    private static final List<Map<String, Object>> ORDERS = new ArrayList<>();
    private static final AtomicInteger ORDER_SEQ = new AtomicInteger(1000);

    static {
        reset();
    }

    private SiteStore() {}

    public static synchronized void reset() {
        CATALOG.clear();
        BY_SKU.clear();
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
        Map<String, Object> p = Java8.linkedMap(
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
        );
        CATALOG.add(p);
        BY_SKU.put(sku, p);
    }

    public static String formatCents(int cents) {
        return String.format(Locale.US, "$%.2f", cents / 100.0);
    }

    public static String orEmpty(String v) {
        return v == null ? "" : v;
    }

    public static synchronized List<Map<String, Object>> products() {
        List<Map<String, Object>> out = new ArrayList<>(CATALOG.size());
        for (Map<String, Object> p : CATALOG) out.add(new LinkedHashMap<>(p));
        return out;
    }

    public static synchronized List<Map<String, Object>> featuredProducts() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> p : CATALOG) {
            if (Boolean.TRUE.equals(p.get("featured"))) out.add(new LinkedHashMap<>(p));
        }
        return out;
    }

    public static synchronized Map<String, Object> findProduct(String sku) {
        if (sku == null) return null;
        Map<String, Object> p = BY_SKU.get(sku.trim());
        return p != null ? new LinkedHashMap<>(p) : null;
    }

    public static synchronized List<Map<String, Object>> relatedProducts(String sku) {
        Map<String, Object> cur = sku != null ? BY_SKU.get(sku.trim()) : null;
        String cat = cur != null ? String.valueOf(cur.get("category")) : "";
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> p : CATALOG) {
            if (p.get("sku").equals(sku)) continue;
            if (cat.equals(p.get("category"))) out.add(new LinkedHashMap<>(p));
        }
        for (Map<String, Object> p : CATALOG) {
            if (out.size() >= 3) break;
            if (p.get("sku").equals(sku) || cat.equals(p.get("category"))) continue;
            out.add(new LinkedHashMap<>(p));
        }
        return out.size() > 3 ? new ArrayList<>(out.subList(0, 3)) : out;
    }

    public static synchronized List<Map<String, Object>> cartItems() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, Integer> e : CART.entrySet()) {
            Map<String, Object> p = BY_SKU.get(e.getKey());
            int qty = e.getValue() != null ? e.getValue().intValue() : 0;
            if (p == null || qty <= 0) continue;
            int priceCents = ((Number) p.get("priceCents")).intValue();
            int lineCents = priceCents * qty;
            items.add(Java8.linkedMap(
                "sku", p.get("sku"),
                "name", p.get("name"),
                "category", p.get("category"),
                "categoryLabel", p.get("categoryLabel"),
                "weight", p.get("weight"),
                "priceCents", priceCents,
                "priceFormatted", formatCents(priceCents),
                "qty", qty,
                "lineCents", lineCents,
                "lineFormatted", formatCents(lineCents)
            ));
        }
        return items;
    }

    public static synchronized List<Map<String, Object>> addToCart(String sku, int qty) {
        if (sku == null || !BY_SKU.containsKey(sku.trim())) {
            throw new IllegalArgumentException("Unknown product SKU: " + sku);
        }
        int add = Math.max(1, Math.min(20, qty));
        String key = sku.trim();
        int cur = CART.containsKey(key) ? CART.get(key).intValue() : 0;
        CART.put(key, Math.min(99, cur + add));
        return cartItems();
    }

    public static synchronized List<Map<String, Object>> setCartQty(String sku, int qty) {
        if (sku == null || !BY_SKU.containsKey(sku.trim())) {
            return cartItems();
        }
        String key = sku.trim();
        if (qty <= 0) {
            CART.remove(key);
        } else {
            CART.put(key, Math.min(99, qty));
        }
        return cartItems();
    }

    public static synchronized List<Map<String, Object>> removeFromCart(String sku) {
        if (sku != null) CART.remove(sku.trim());
        return cartItems();
    }

    public static synchronized Map<String, Object> checkout(String customerName, String email, String note) {
        List<Map<String, Object>> items = cartItems();
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Your cart is empty. Add a tea or ceramic piece first.");
        }
        String cleanName = customerName == null ? "" : customerName.trim();
        String cleanEmail = email == null ? "" : email.trim();
        if (cleanName.length() < 2) {
            throw new IllegalArgumentException("Please enter your full name (at least 2 characters).");
        }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            throw new IllegalArgumentException("Please enter a valid email address for your receipt.");
        }
        int subtotal = 0;
        int totalQty = 0;
        for (Map<String, Object> it : items) {
            subtotal += ((Number) it.get("lineCents")).intValue();
            totalQty += ((Number) it.get("qty")).intValue();
        }
        int shipping = subtotal >= 4500 ? 0 : 600;
        int total = subtotal + shipping;
        String orderId = "KOTO-" + ORDER_SEQ.incrementAndGet();
        Map<String, Object> order = Java8.linkedMap(
            "orderId", orderId,
            "customerName", cleanName,
            "email", cleanEmail,
            "note", note == null ? "" : note.trim(),
            "itemCount", totalQty,
            "subtotalFormatted", formatCents(subtotal),
            "shippingFormatted", shipping == 0 ? "Free" : formatCents(shipping),
            "totalFormatted", formatCents(total),
            "placedAt", TS_FMT.format(Instant.now())
        );
        ORDERS.add(order);
        CART.clear();
        return order;
    }

    public static synchronized Map<String, Object> stats() {
        List<Map<String, Object>> items = cartItems();
        int count = 0;
        int subtotal = 0;
        for (Map<String, Object> it : items) {
            count += ((Number) it.get("qty")).intValue();
            subtotal += ((Number) it.get("lineCents")).intValue();
        }
        return Java8.linkedMap(
            "products", CATALOG.size(),
            "cartCount", count,
            "cartSubtotal", formatCents(subtotal),
            "ordersPlaced", ORDERS.size()
        );
    }
}
