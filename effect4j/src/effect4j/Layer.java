package effect4j;

/// Minimal layer: builds one service and adds it to a context.
public final class Layer<S> {
    private final Context.Tag<S> tag;
    private final Effect<S, ?> build;

    private Layer(Context.Tag<S> tag, Effect<S, ?> build) {
        this.tag = tag;
        this.build = build;
    }

    public static <S> Layer<S> effect(Context.Tag<S> tag, Effect<S, ?> build) {
        return new Layer<>(tag, build);
    }

    public Context.Tag<S> tag() {
        return tag;
    }

    /// Runs the build effect (with `base` as context) and returns base + the new service.
    public Effect<Context, Object> buildInto(Context base) {
        return ctx -> {
            Exit<S, ?> ex;
            try {
                ex = Eff.withContext(base, () -> build.runExit(base));
            } catch (Throwable t) {
                return Exit.die(t);
            }
            if (ex instanceof Exit.Success<S, ?> s) {
                return Exit.succeed(base.add(tag, s.value()));
            } else if (ex instanceof Exit.Failure<S, ?> f) {
                return Exit.fail((Object) f.error());
            } else if (ex instanceof Exit.Die<S, ?> d) {
                return Exit.die(d.defect());
            }
            throw new IllegalStateException("unreachable");
        };
    }
}
