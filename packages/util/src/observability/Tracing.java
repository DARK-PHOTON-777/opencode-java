package opencode.util.observability;

import effect4j.Context;
import effect4j.Effect;

/** Port of util/src/observability/tracing.ts. */
public final class Tracing {
  private Tracing() {}

  /** Stand-in for effect's {@code Tracer.ParentSpan} service tag (effect4j has no Tracer module). */
  public static final Context.Tag<Object> ParentSpan = Context.Tag.of("effect/Tracer/ParentSpan", Object.class);

  /** ParentSpan is optional, so removing it never takes away a requirement of the effect. */
  public static <A, E> Effect<A, E> withoutParentSpan(Effect<A, E> effect) {
    return ctx -> effect.runExit(ctx.omit(ParentSpan));
  }
}
