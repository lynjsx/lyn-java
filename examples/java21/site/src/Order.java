package dev.lyn.compiled;

public record Order(
    String orderId, String customerName, String email, String note, int itemCount,
    String subtotalFormatted, String shippingFormatted, String totalFormatted, String placedAt
) {}
