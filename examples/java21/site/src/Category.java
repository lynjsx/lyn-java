package dev.lyn.compiled;

/** The shelves of the shop: the key in the page's address, and the name on the page. */
enum Category {
    TEA("tea", "Loose-Leaf Tea"),
    CERAMICS("ceramics", "Ceramics"),
    TOOLS("tools", "Tea Tools");

    final String key;
    final String label;

    Category(String key, String label) {
        this.key = key;
        this.label = label;
    }
}
