package dev.lyn.compiled;

/** A card on the board. Lyn sends a record to the browser as an object with these names, in this order. */
public record Task(String id, String title, String col, String priority) {
    public Task moveTo(String column) {
        return new Task(id, title, column, priority);
    }
}
