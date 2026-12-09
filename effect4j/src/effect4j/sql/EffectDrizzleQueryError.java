package effect4j.sql;

/// Minimal shim of drizzle-orm's `EffectDrizzleQueryError`: a query failure whose `cause` is either an
/// `effect4j.Cause` (holding the SqlError) or a raw error.
public class EffectDrizzleQueryError extends RuntimeException {
    private final Object causeValue;

    public EffectDrizzleQueryError(String message, Object cause) {
        super(message, cause instanceof Throwable t ? t : null);
        this.causeValue = cause;
    }

    /// The upstream `cause` property (may be a Cause, not only a Throwable).
    public Object causeValue() {
        return causeValue;
    }
}
