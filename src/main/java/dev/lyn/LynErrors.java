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

    /** Several compile errors at once (javac reports every error in a build); the first is this error's location. */
    public static class CompileErrors extends CompileError {
        public final java.util.List<CompileError> errors;

        public CompileErrors(java.util.List<CompileError> errors) {
            super(errors.get(0).rawMessage, errors.get(0).file, errors.get(0).line, errors.get(0).col);
            this.errors = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(errors));
        }

        @Override
        public String getMessage() {
            StringBuilder sb = new StringBuilder();
            for (CompileError e : errors) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(e.file).append(':').append(e.line).append(':').append(e.col).append(": ").append(e.rawMessage);
            }
            return sb.toString();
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
