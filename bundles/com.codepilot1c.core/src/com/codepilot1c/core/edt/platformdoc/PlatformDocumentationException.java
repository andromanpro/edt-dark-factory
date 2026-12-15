package com.codepilot1c.core.edt.platformdoc;

/**
 * Exception for platform documentation operations.
 */
public class PlatformDocumentationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final PlatformDocumentationErrorCode code;
    private final boolean recoverable;
    private final java.util.List<String> suggestions;

    public PlatformDocumentationException(PlatformDocumentationErrorCode code, String message, boolean recoverable) {
        this(code, message, recoverable, null);
    }

    static PlatformDocumentationException missingGlobal(String message, java.util.List<String> suggestions) {
        return new PlatformDocumentationException(PlatformDocumentationErrorCode.GLOBAL_SYMBOL_NOT_FOUND,
                message, true, null, suggestions);
    }

    public java.util.List<String> getSuggestions() {
        return suggestions;
    }

    public PlatformDocumentationException(
            PlatformDocumentationErrorCode code,
            String message,
            boolean recoverable,
            Throwable cause) {
        this(code, message, recoverable, cause, java.util.List.of());
    }

    private PlatformDocumentationException(PlatformDocumentationErrorCode code, String message,
            boolean recoverable, Throwable cause, java.util.List<String> suggestions) {
        super(message, cause);
        this.suggestions = java.util.List.copyOf(suggestions);
        this.code = code;
        this.recoverable = recoverable;
    }

    public PlatformDocumentationErrorCode getCode() {
        return code;
    }

    public boolean isRecoverable() {
        return recoverable;
    }
}
