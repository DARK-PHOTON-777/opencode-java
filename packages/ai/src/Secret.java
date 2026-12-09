package opencode.ai;

import java.util.Objects;

/**
 * A credential that never prints itself: toString and toJSON give "&lt;redacted&gt;".
 * {@link #value(Secret)} is the only way to read it.
 */
public final class Secret {
    private static final String REDACTED = "<redacted>";

    private final String value;

    private Secret(String value) {
        this.value = value;
    }

    public static Secret make(String value) {
        return new Secret(value);
    }

    public static String value(Secret secret) {
        return secret.value;
    }

    /** Whether the secret is the "&lt;redacted&gt;" placeholder a printed one leaves, not a credential. */
    public static boolean isPlaceholder(Secret secret) {
        return Objects.equals(secret.value, REDACTED);
    }

    @Override
    public String toString() {
        return REDACTED;
    }

    public String toJSON() {
        return REDACTED;
    }
}
