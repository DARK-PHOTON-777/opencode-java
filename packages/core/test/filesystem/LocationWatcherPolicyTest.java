package opencode.core.filesystem;

import static effect4j.test.Expect.expect;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Scope;
import effect4j.test.T;
import java.util.ArrayList;
import java.util.List;
import opencode.core.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors test/filesystem/location-watcher-policy.test.ts (describe LocationWatcherPolicy). */
@DisplayName("LocationWatcherPolicy")
class LocationWatcherPolicyTest {

    /** Builds the policy service and a scope, then runs the body with both in context. */
    private static <A> A withPolicy(Eff.Body<A> body) {
        return T.scoped(() -> {
            // Layer.build owns its resources in the ambient Scope, so the scope must be in context before building.
            Scope.Closeable scope = Scope.makeUnsafe();
            Context scoped = Context.make(Scope.TAG, scope);
            Context services = T.run(Layer.build(LocationWatcherPolicy.layer()), scoped);
            Context ctx = Context.merge(services, scoped);
            return T.run(Effect.<A, Object>fn(body), ctx);
        });
    }

    @Test
    @DisplayName("reads batched registrations and disposals before notifying observers")
    void readsBatchedRegistrations() {
        withPolicy(() -> {
            LocationWatcherPolicy.Interface policy = Eff.await(Effect.<LocationWatcherPolicy.Interface, Object>service(LocationWatcherPolicy.Service));
            List<List<String>> observed = new ArrayList<>();
            Eff.await(policy.observe(ignore -> Effect.sync(() -> {
                expect(policy.current()).toEqual(ignore);
                observed.add(new ArrayList<>(ignore));
                return null;
            })));

            Eff.await(State.batch(Effect.fn(() -> {
                Eff.await(policy.transform(editor -> editor.add(List.of("node_modules"))));
                expect(policy.current()).toEqual(List.of("node_modules"));
                State.Registration overlay = Eff.await(policy.transform(editor -> editor.add(List.of(".git"))));
                expect(policy.current()).toEqual(List.of("node_modules", ".git"));
                expect(observed).toEqual(List.of());

                Eff.await(overlay.dispose());
                expect(policy.current()).toEqual(List.of("node_modules"));
                expect(observed).toEqual(List.of());
                return null;
            })));

            expect(observed).toEqual(List.of(List.of("node_modules")));
            return null;
        });
    }

    @Test
    @DisplayName("passes the latest policy to later observers after a reentrant registration")
    void passesLatestPolicyAfterReentrantRegistration() {
        withPolicy(() -> {
            LocationWatcherPolicy.Interface policy = Eff.await(Effect.<LocationWatcherPolicy.Interface, Object>service(LocationWatcherPolicy.Service));
            Scope scope = Eff.await(Effect.<Scope, Object>service(Scope.TAG));
            List<List<String>> observed = new ArrayList<>();
            boolean[] reentered = {false};
            Eff.await(policy.observe(ignore -> Effect.fn(() -> {
                if (reentered[0]) return null;
                reentered[0] = true;
                Eff.await(Scope.provide(scope, policy.transform(editor -> editor.add(List.of(".git")))));
                expect(policy.current()).toEqual(List.of("node_modules", ".git"));
                return null;
            })));
            Eff.await(policy.observe(ignore -> Effect.sync(() -> {
                expect(policy.current()).toEqual(ignore);
                observed.add(new ArrayList<>(ignore));
                return null;
            })));

            Eff.await(policy.transform(editor -> editor.add(List.of("node_modules"))));

            expect(policy.current()).toEqual(List.of("node_modules", ".git"));
            expect(observed).toEqual(List.of(
                    List.of("node_modules", ".git"),
                    List.of("node_modules", ".git")));
            return null;
        });
    }
}
