package dev.lyn;

import java.util.Map;

public final class LynErrors {
    private LynErrors() {}

    public static class LynException extends RuntimeException {
        public LynException(String message) { super(message); }
        public LynException(String message, Throwable cause) { super(message, cause); }
    }

    public static class CompileError extends LynException {
        public final String file;
        public final int line;
        public final int col;
        public final String rawMessage;

        public CompileError(String rawMessage, String file, int line, int col) {
            super(file + ":" + line + ":" + col + ": " + rawMessage);
            this.file = file;
            this.line = line;
            this.col = col;
            this.rawMessage = rawMessage;
        }
    }

    public static class HttpError extends LynException {
        public final int status;

        public HttpError(String message, int status) {
            super(message);
            this.status = status;
        }
    }

    public static class ValidationError extends HttpError {
        public final Map<String, Object> errors;

        public ValidationError(String message, Map<String, Object> errors) {
            super(message, 422);
            this.errors = errors;
        }
    }
}
