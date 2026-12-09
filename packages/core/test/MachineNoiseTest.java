package opencode.core.machine;

import static effect4j.test.Expect.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import opencode.core.machine.Noise.CipherStateSnapshot;
import opencode.core.machine.Noise.Failure;
import opencode.core.machine.Noise.Handshake;
import opencode.core.machine.Noise.KeyPair;
import opencode.core.machine.Noise.Options;
import opencode.core.machine.Noise.Result;
import opencode.core.machine.Noise.Transport;
import opencode.core.machine.Noise.TransportSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of packages/core/test/machine-noise.test.ts. */
class MachineNoiseTest {
    // Every Noise_XX_25519_AESGCM_SHA256 vector in tests/vectors/cacophony.txt and tests/vectors/snow.txt of
    // https://github.com/mcginty/snow at commit 8ac60f51cfe3e010c84f0a454cc575ad9204fa12, copied unchanged.
    private static final JsonNode VECTORS = loadVectors();

    private static JsonNode loadVectors() {
        try {
            return new ObjectMapper().readTree(new File("packages/core/test/fixture/noise-xx-vectors.json"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private static String hex(byte[] value) {
        return HexFormat.of().formatHex(value);
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static <A> A ok(Result<A> result) {
        return result.getOrThrow();
    }

    private static byte[] flip(byte[] message, int bit) {
        byte[] copy = message.clone();
        copy[bit >> 3] ^= (byte) (1 << (bit & 7));
        return copy;
    }

    private static void eq(byte[] actual, byte[] expected) {
        if (!Arrays.equals(actual, expected))
            throw new AssertionError("expected " + (expected == null ? "null" : hex(expected)) + " got "
                    + (actual == null ? "null" : hex(actual)));
    }

    private static void fails(Result<?> actual, Failure failure) {
        expect(actual).toEqual(new Noise.Err<>(failure));
    }

    private static KeyPair copy(KeyPair p) {
        return new KeyPair(p.publicKey().clone(), p.privateKey().clone());
    }

    record Sides(KeyPair initiatorStatic, KeyPair responderStatic, Handshake initiator, Handshake responder) {
        Sides withInitiator(Handshake h) {
            return new Sides(initiatorStatic, responderStatic, h, responder);
        }
    }

    private static Sides pair() {
        return pair(text("opencode"));
    }

    private static Sides pair(byte[] prologue) {
        KeyPair initiatorStatic = Noise.generateKeyPair();
        KeyPair responderStatic = Noise.generateKeyPair();
        return new Sides(
                initiatorStatic,
                responderStatic,
                ok(Noise.handshake(new Options(true, prologue, initiatorStatic))),
                ok(Noise.handshake(new Options(false, prologue, responderStatic))));
    }

    private static List<byte[]> complete(Sides sides) {
        return complete(sides, null);
    }

    /** Runs the whole handshake, from message 1 if the initiator has already written it, and returns its messages. */
    private static List<byte[]> complete(Sides sides, byte[] written) {
        byte[] first = written != null ? written : ok(sides.initiator().write(text("one")));
        eq(ok(sides.responder().read(first)), text("one"));
        byte[] second = ok(sides.responder().write(text("two")));
        eq(ok(sides.initiator().read(second)), text("two"));
        byte[] third = ok(sides.initiator().write(text("three")));
        eq(ok(sides.responder().read(third)), text("three"));
        return List.of(first, second, third);
    }

    record Pair(Transport initiator, Transport responder) {}

    private static Pair transport() {
        Sides sides = pair();
        complete(sides);
        return new Pair(ok(sides.initiator().split()), ok(sides.responder().split()));
    }

    private static Handshake vectorHandshake(JsonNode v, boolean initiator) {
        String p = initiator ? "init_" : "resp_";
        return ok(Noise.handshake(new Options(
                initiator,
                hex(v.get(p + "prologue").asText()),
                ok(Noise.keyPair(hex(v.get(p + "static").asText()))),
                ok(Noise.keyPair(hex(v.get(p + "ephemeral").asText()))))));
    }

    @Test
    @DisplayName("reproduces every published Noise_XX_25519_AESGCM_SHA256 vector")
    void vectors() {
        List<JsonNode> all = new ArrayList<>();
        VECTORS.get("cacophony.txt").forEach(all::add);
        VECTORS.get("snow.txt").forEach(all::add);
        expect(all).toHaveLength(2);
        for (JsonNode vector : all) {
            expect(vector.get("protocol_name").asText()).toBe("Noise_XX_25519_AESGCM_SHA256");
            Handshake initiator = vectorHandshake(vector, true);
            Handshake responder = vectorHandshake(vector, false);
            JsonNode messages = vector.get("messages");
            // Messages alternate direction from the initiator's first, through the handshake and on into transport.
            Set<String> hashes = new HashSet<>();
            for (int index = 0; index < 3; index++) {
                JsonNode message = messages.get(index);
                Handshake sender = index % 2 == 0 ? initiator : responder;
                Handshake receiver = index % 2 == 0 ? responder : initiator;
                expect(hex(ok(sender.write(hex(message.get("payload").asText()))))).toBe(message.get("ciphertext").asText());
                eq(ok(receiver.read(hex(message.get("ciphertext").asText()))), hex(message.get("payload").asText()));
                // The link signs h after messages 1 and 2, so both sides must agree on it at every step.
                eq(initiator.hash(), responder.hash());
                hashes.add(hex(initiator.hash()));
            }
            expect(hashes.size()).toBe(3);
            if (vector.has("handshake_hash")) expect(hex(initiator.hash())).toBe(vector.get("handshake_hash").asText());
            eq(initiator.remoteStatic(), ok(Noise.keyPair(hex(vector.get("resp_static").asText()))).publicKey());
            eq(responder.remoteStatic(), ok(Noise.keyPair(hex(vector.get("init_static").asText()))).publicKey());
            Transport initiatorTransport = ok(initiator.split());
            Transport responderTransport = ok(responder.split());
            for (int index = 0; index < messages.size() - 3; index++) {
                JsonNode message = messages.get(index + 3);
                // Transport message 0 is the fourth message overall, so the responder sends first.
                Transport sender = index % 2 == 0 ? responderTransport : initiatorTransport;
                Transport receiver = index % 2 == 0 ? initiatorTransport : responderTransport;
                expect(hex(ok(sender.send().encrypt(hex(message.get("payload").asText())))))
                        .toBe(message.get("ciphertext").asText());
                eq(ok(receiver.receive().decrypt(hex(message.get("ciphertext").asText()))), hex(message.get("payload").asText()));
            }
        }
    }

    @Test
    @DisplayName("a handshake with fresh keys authenticates both sides and carries messages both ways")
    void freshKeys() {
        Sides sides = pair();
        expect(sides.initiator().remoteStatic()).toBeUndefined();
        eq(sides.initiator().hash(), sides.responder().hash());
        complete(sides);
        eq(sides.initiator().remoteStatic(), sides.responderStatic().publicKey());
        eq(sides.responder().remoteStatic(), sides.initiatorStatic().publicKey());
        expect(sides.initiator().hash().length).toBe(32);
        eq(sides.initiator().hash(), sides.responder().hash());
        Transport initiator = ok(sides.initiator().split());
        Transport responder = ok(sides.responder().split());
        for (int round : new int[] {0, 1, 2}) {
            eq(ok(responder.receive().decrypt(ok(initiator.send().encrypt(text("up " + round))))), text("up " + round));
            eq(ok(initiator.receive().decrypt(ok(responder.send().encrypt(text("down " + round))))), text("down " + round));
        }
        eq(ok(responder.receive().decrypt(ok(initiator.send().encrypt(new byte[0])))), new byte[0]);
    }

    @Test
    @DisplayName("a flipped bit in any handshake message fails the handshake")
    void flippedHandshake() {
        // One bit per byte, a different bit each time, so the ignored top bit of an X25519 key is covered too.
        List<byte[]> msgs = complete(pair());
        for (int index = 0; index < msgs.size(); index++) {
            for (int byteIx = 0; byteIx < msgs.get(index).length; byteIx++) {
                int bit = byteIx * 8 + (byteIx % 8);
                Sides sides = pair();
                byte[] sent = ok(sides.initiator().write(text("one")));
                byte[] first = index == 0 ? flip(sent, bit) : sent;
                // Message 1 is not authenticated; tampering shows when the initiator reads message 2, which binds it.
                expect(sides.responder().read(first).isSuccess()).toBe(true);
                byte[] reply = ok(sides.responder().write(text("two")));
                Result<byte[]> second = sides.initiator().read(index == 1 ? flip(reply, bit) : reply);
                if (index < 2) {
                    fails(second, Failure.BadMessage);
                    expect(sides.initiator().remoteStatic()).toBeUndefined();
                    continue;
                }
                fails(sides.responder().read(flip(ok(sides.initiator().write(text("three"))), bit)), Failure.BadMessage);
                expect(sides.responder().remoteStatic()).toBeUndefined();
                expect(sides.responder().hash()).toBeUndefined();
                fails(sides.responder().split(), Failure.WrongStep);
            }
        }
    }

    @Test
    @DisplayName("a flipped bit in a transport message fails and ends the receiver")
    void flippedTransport() {
        int length = ok(transport().initiator().send().encrypt(text("hello"))).length * 8;
        for (int bit = 0; bit < length; bit++) {
            Pair sides = transport();
            byte[] sealed = ok(sides.initiator().send().encrypt(text("hello")));
            fails(sides.responder().receive().decrypt(flip(sealed, bit)), Failure.BadMessage);
            fails(sides.responder().receive().decrypt(sealed), Failure.WrongStep);
        }
    }

    @Test
    @DisplayName("a transport message decrypts only once and only in order")
    void onlyOnce() {
        Pair replay = transport();
        byte[] sealed = ok(replay.initiator().send().encrypt(text("once")));
        eq(ok(replay.responder().receive().decrypt(sealed)), text("once"));
        fails(replay.responder().receive().decrypt(sealed), Failure.BadMessage);

        Pair reorder = transport();
        byte[] first = ok(reorder.initiator().send().encrypt(text("first")));
        byte[] second = ok(reorder.initiator().send().encrypt(text("second")));
        fails(reorder.responder().receive().decrypt(second), Failure.BadMessage);
        fails(reorder.responder().receive().decrypt(first), Failure.WrongStep);

        Pair truncated = transport();
        fails(truncated.responder().receive().decrypt(new byte[15]), Failure.BadMessage);
    }

    // The key schedule outside Noise.java: in XX the chaining key depends only on ee, es and se.
    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[][] hkdf(byte[] chainingKey, byte[] input) {
        byte[] temp = hmac(chainingKey, input);
        byte[] first = hmac(temp, new byte[] {1});
        return new byte[][] {first, hmac(temp, concat(first, new byte[] {2}))};
    }

    private static byte[] seal(byte[] key, BigInteger n, byte[] plaintext) {
        try {
            byte[] nonce = new byte[12];
            for (int i = 0; i < 8; i++) nonce[11 - i] = n.shiftRight(8 * i).byteValue();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            return cipher.doFinal(plaintext);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] rekey(byte[] key) {
        return Arrays.copyOf(seal(key, BigInteger.TWO.pow(64).subtract(BigInteger.ONE), new byte[32]), 32);
    }

    private static byte[] publicOf(String privateKey) {
        return ok(Noise.keyPair(hex(privateKey))).publicKey();
    }

    @Test
    @DisplayName("a rekey sets k to REKEY(k) and keeps the nonce, and a receiver that skips it fails")
    void rekeyTest() {
        JsonNode vector = VECTORS.get("cacophony.txt").get(0);
        // Fixed keys make every handshake give the same transport keys, so two receivers can hold the same CipherState.
        java.util.function.Supplier<Pair> fixed = () -> {
            Handshake initiator = vectorHandshake(vector, true);
            Handshake responder = vectorHandshake(vector, false);
            complete(new Sides(Noise.generateKeyPair(), Noise.generateKeyPair(), initiator, responder));
            return new Pair(ok(initiator.split()), ok(responder.split()));
        };
        byte[] name = new byte[32];
        byte[] protocol = text("Noise_XX_25519_AESGCM_SHA256");
        System.arraycopy(protocol, 0, name, 0, protocol.length);
        byte[] chainingKey = name;
        String ie = vector.get("init_ephemeral").asText();
        String is = vector.get("init_static").asText();
        String re = vector.get("resp_ephemeral").asText();
        String rs = vector.get("resp_static").asText();
        for (byte[] shared : new byte[][] {
            X25519.sharedSecret(hex(ie), publicOf(re)),
            X25519.sharedSecret(hex(ie), publicOf(rs)),
            X25519.sharedSecret(hex(is), publicOf(re)),
        }) chainingKey = hkdf(chainingKey, shared)[0];
        byte[][] keys = hkdf(chainingKey, new byte[0]);
        byte[] initiatorKey = keys[0];
        byte[] responderKey = keys[1];

        for (int which = 0; which < 2; which++) {
            boolean initiatorSends = which == 0;
            byte[] key = initiatorSends ? initiatorKey : responderKey;
            Pair sides = fixed.get();
            Pair skipping = fixed.get();
            Transport sender = initiatorSends ? sides.initiator() : sides.responder();
            Transport receiver = initiatorSends ? sides.responder() : sides.initiator();
            Transport skippingReceiver = initiatorSends ? skipping.responder() : skipping.initiator();
            List<byte[]> sealed = new ArrayList<>();
            for (int n = 0; n < 3; n++) {
                sealed.add(ok(sender.send().encrypt(text("message " + n))));
                sender.send().rekey();
            }
            // Message n is sealed under a key rekeyed n times, at nonce n.
            eq(sealed.get(0), seal(key, BigInteger.ZERO, text("message 0")));
            eq(sealed.get(1), seal(rekey(key), BigInteger.ONE, text("message 1")));
            eq(sealed.get(2), seal(rekey(rekey(key)), BigInteger.TWO, text("message 2")));
            for (int n = 0; n < sealed.size(); n++) {
                eq(ok(receiver.receive().decrypt(sealed.get(n))), text("message " + n));
                receiver.receive().rekey();
            }
            eq(ok(skippingReceiver.receive().decrypt(sealed.get(0))), text("message 0"));
            fails(skippingReceiver.receive().decrypt(sealed.get(1)), Failure.BadMessage);
        }
    }

    @Test
    @DisplayName("a call out of turn fails and ends the handshake")
    void outOfTurn() {
        Sides readFirst = pair();
        fails(readFirst.initiator().read(new byte[32]), Failure.WrongStep);
        fails(readFirst.initiator().write(text("one")), Failure.WrongStep);

        Sides writeFirst = pair();
        fails(writeFirst.responder().write(text("two")), Failure.WrongStep);
        fails(writeFirst.responder().read(ok(writeFirst.initiator().write(text("one")))), Failure.WrongStep);

        Sides early = pair();
        fails(early.initiator().split(), Failure.WrongStep);
        fails(early.initiator().write(text("one")), Failure.WrongStep);

        Sides twice = pair();
        complete(twice);
        expect(twice.initiator().split().isSuccess()).toBe(true);
        fails(twice.initiator().split(), Failure.WrongStep);

        Sides after = pair();
        complete(after);
        fails(after.initiator().write(text("four")), Failure.WrongStep);
        expect(after.initiator().hash()).toBeUndefined();
        fails(after.initiator().split(), Failure.WrongStep);
    }

    @Test
    @DisplayName("the largest payloads fill a 65535-byte message and one byte more is refused")
    void largest() {
        // The link and the Rust worker rely on these four numbers.
        Sides first = pair();
        expect(ok(first.initiator().write(new byte[65_503])).length).toBe(65_535);
        fails(pair().initiator().write(new byte[65_504]), Failure.TooLong);

        java.util.function.IntFunction<Object[]> second = size -> {
            Sides sides = pair();
            ok(sides.responder().read(ok(sides.initiator().write(new byte[0]))));
            return new Object[] {sides, sides.responder().write(new byte[size])};
        };
        @SuppressWarnings("unchecked")
        Result<byte[]> m1 = (Result<byte[]>) second.apply(65_439)[1];
        expect(ok(m1).length).toBe(65_535);
        @SuppressWarnings("unchecked")
        Result<byte[]> m2 = (Result<byte[]>) second.apply(65_440)[1];
        fails(m2, Failure.TooLong);

        java.util.function.IntFunction<Result<byte[]>> third = size -> {
            Object[] s = second.apply(0);
            Sides sides = (Sides) s[0];
            @SuppressWarnings("unchecked")
            Result<byte[]> message = (Result<byte[]>) s[1];
            ok(sides.initiator().read(ok(message)));
            return sides.initiator().write(new byte[size]);
        };
        expect(ok(third.apply(65_471)).length).toBe(65_535);
        fails(third.apply(65_472), Failure.TooLong);

        fails(pair().responder().read(new byte[65_536]), Failure.TooLong);

        Pair sides = transport();
        expect(ok(sides.initiator().send().encrypt(new byte[65_519])).length).toBe(65_535);
        fails(sides.initiator().send().encrypt(new byte[65_520]), Failure.TooLong);
        fails(sides.initiator().send().encrypt(text("after")), Failure.WrongStep);
        fails(sides.responder().receive().decrypt(new byte[65_536]), Failure.TooLong);
    }

    @Test
    @DisplayName("a role changed on the options after construction does not reach the handshake")
    void roleChanged() {
        // Options is an immutable record here, so "changing it afterwards" can only mean building a different one;
        // the handshake built from the original must keep its role.
        Options options = new Options(true, text("opencode"), Noise.generateKeyPair());
        Sides base = pair();
        Sides sides = base.withInitiator(ok(Noise.handshake(options)));
        new Options(false, options.prologue(), options.static_());
        complete(sides);
        Transport initiator = ok(sides.initiator().split());
        Transport responder = ok(sides.responder().split());
        eq(ok(responder.receive().decrypt(ok(initiator.send().encrypt(text("up"))))), text("up"));
        eq(ok(initiator.receive().decrypt(ok(responder.send().encrypt(text("down"))))), text("down"));
    }

    @Test
    @DisplayName("never keeps an array its caller holds")
    void neverKeeps() {
        // A handshake that kept its input would see the caller reuse the buffer.
        Sides sides = pair();
        byte[] first = ok(sides.initiator().write(text("one"))).clone();
        byte[] payload = ok(sides.responder().read(first));
        Arrays.fill(first, (byte) 0);
        eq(payload, text("one"));
        byte[] second = ok(sides.responder().write(text("two"))).clone();
        eq(ok(sides.initiator().read(second)), text("two"));
        Arrays.fill(second, (byte) 0);
        eq(ok(sides.responder().read(ok(sides.initiator().write(text("three"))))), text("three"));

        KeyPair initiatorStatic = Noise.generateKeyPair();
        KeyPair responderStatic = Noise.generateKeyPair();
        KeyPair expectedInitiator = copy(initiatorStatic);
        KeyPair expectedResponder = copy(responderStatic);
        Sides keyed = new Sides(
                initiatorStatic,
                responderStatic,
                ok(Noise.handshake(new Options(true, text("p"), initiatorStatic))),
                ok(Noise.handshake(new Options(false, text("p"), responderStatic))));
        Arrays.fill(initiatorStatic.publicKey(), (byte) 1);
        Arrays.fill(initiatorStatic.privateKey(), (byte) 1);
        Arrays.fill(responderStatic.publicKey(), (byte) 2);
        complete(keyed);
        eq(keyed.responder().remoteStatic(), expectedInitiator.publicKey());
        eq(keyed.initiator().remoteStatic(), expectedResponder.publicKey());

        KeyPair ephemeral = Noise.generateKeyPair();
        Sides fixed = pair();
        Handshake initiator = ok(Noise.handshake(new Options(true, text("opencode"), fixed.initiatorStatic(), ephemeral)));
        byte[] sent = ephemeral.publicKey().clone();
        Arrays.fill(ephemeral.publicKey(), (byte) 3);
        Arrays.fill(ephemeral.privateKey(), (byte) 3);
        byte[] message = ok(initiator.write(text("one")));
        eq(Arrays.copyOfRange(message, 0, 32), sent);
        complete(fixed.withInitiator(initiator), message);

        byte[] privateKey = hex(VECTORS.get("cacophony.txt").get(0).get("init_static").asText());
        KeyPair derived = ok(Noise.keyPair(privateKey));
        Arrays.fill(privateKey, (byte) 0);
        eq(derived.privateKey(), hex(VECTORS.get("cacophony.txt").get(0).get("init_static").asText()));
    }

    @Test
    @DisplayName("never hands out an array it keeps")
    void neverHandsOut() {
        Sides sides = pair();
        complete(sides);
        byte[] hash = sides.initiator().hash();
        byte[] remote = sides.initiator().remoteStatic();
        Arrays.fill(hash, (byte) 0);
        Arrays.fill(remote, (byte) 0);
        eq(sides.initiator().hash(), sides.responder().hash());
        eq(sides.initiator().remoteStatic(), sides.responderStatic().publicKey());
    }

    @Test
    @DisplayName("refuses a key that is not 32 bytes")
    void refusesKey() {
        for (int size : new int[] {0, 31, 33, 64}) {
            byte[] k = new byte[size];
            Arrays.fill(k, (byte) 9);
            fails(Noise.keyPair(k), Failure.BadKey);
        }
        KeyPair good = Noise.generateKeyPair();
        Options[] bad = {
            new Options(true, text("p"), new KeyPair(new byte[31], good.privateKey())),
            new Options(true, text("p"), new KeyPair(good.publicKey(), new byte[33])),
            new Options(true, text("p"), good, new KeyPair(new byte[0], good.privateKey())),
            new Options(true, text("p"), good, new KeyPair(good.publicKey(), new byte[64])),
        };
        for (Options o : bad) fails(Noise.handshake(o), Failure.BadKey);
    }

    @Test
    @DisplayName("refuses a low-order key share")
    void lowOrder() {
        // X25519 gives the all-zero output for each, which Noise refuses; snow's default resolver uses it instead.
        // The spec permits either, and it only matters against a peer that is already cheating.
        // Zero, one, and a point of order 8: each gives an all-zero X25519 output for every private key.
        for (byte[] point : new byte[][] {
            new byte[32],
            hex("0100000000000000000000000000000000000000000000000000000000000000"),
            hex("e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800"),
        }) {
            Sides sides = pair();
            // Message 1 carries no DH; the responder fails at "ee", when it first uses the key.
            eq(ok(sides.responder().read(point)), new byte[0]);
            fails(sides.responder().write(text("two")), Failure.BadMessage);
        }
    }

    @Test
    @DisplayName("two handshakes with the same static keys use fresh ephemeral keys")
    void freshEphemeral() {
        byte[] prologue = text("opencode");
        KeyPair initiatorStatic = Noise.generateKeyPair();
        KeyPair responderStatic = Noise.generateKeyPair();
        List<byte[][]> messages = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Handshake initiator = ok(Noise.handshake(new Options(true, prologue, initiatorStatic)));
            Handshake responder = ok(Noise.handshake(new Options(false, prologue, responderStatic)));
            byte[] first = ok(initiator.write(new byte[0]));
            ok(responder.read(first));
            messages.add(new byte[][] {first, ok(responder.write(new byte[0]))});
        }
        expect(Arrays.equals(messages.get(0)[0], messages.get(1)[0])).toBe(false);
        expect(Arrays.equals(
                        Arrays.copyOfRange(messages.get(0)[1], 0, 32), Arrays.copyOfRange(messages.get(1)[1], 0, 32)))
                .toBe(false);
    }

    @Test
    @DisplayName("a restored transport carries on byte for byte, before and across a rekey")
    void restored() {
        Pair sides = transport();
        java.util.function.IntFunction<byte[]> say = index -> text("message " + index);
        // A few messages each way first, so both nonces are past zero.
        for (int index : new int[] {0, 1, 2}) {
            eq(ok(sides.responder().receive().decrypt(ok(sides.initiator().send().encrypt(say.apply(index))))), say.apply(index));
            eq(ok(sides.initiator().receive().decrypt(ok(sides.responder().send().encrypt(say.apply(index))))), say.apply(index));
        }
        TransportSnapshot snapshot = ok(sides.initiator().snapshot());
        expect(snapshot.send().nonce()).toBe(BigInteger.valueOf(3));
        expect(snapshot.receive().nonce()).toBe(BigInteger.valueOf(3));
        Transport restored = ok(Noise.restoreTransport(snapshot));
        // A copy each way: filling the snapshot's key changes neither transport.
        Arrays.fill(snapshot.send().key(), (byte) 0);
        eq(ok(restored.snapshot()).send().key(), ok(sides.initiator().snapshot()).send().key());

        // The same message at the same nonce under the same key: the original and the restored copy agree on every byte.
        // Only the copy goes on to send, as a resumed link does.
        java.util.function.IntConsumer twin = index -> {
            byte[] sealed = ok(restored.send().encrypt(say.apply(index)));
            eq(ok(sides.initiator().send().encrypt(say.apply(index))), sealed);
            eq(ok(sides.responder().receive().decrypt(sealed)), say.apply(index));
            byte[] answer = ok(sides.responder().send().encrypt(say.apply(index)));
            eq(ok(restored.receive().decrypt(answer)), say.apply(index));
        };
        twin.accept(3);
        for (Transport side : new Transport[] {restored, sides.initiator()}) side.send().rekey();
        sides.responder().receive().rekey();
        twin.accept(4);

        // Snapshotted right after a rekey: the rekeyed key travels, the nonce is kept.
        restored.receive().rekey();
        sides.responder().send().rekey();
        TransportSnapshot after = ok(restored.snapshot());
        expect(after.send().nonce()).toBe(BigInteger.valueOf(5));
        Transport again = ok(Noise.restoreTransport(after));
        eq(ok(sides.responder().receive().decrypt(ok(again.send().encrypt(say.apply(5))))), say.apply(5));
        eq(ok(again.receive().decrypt(ok(sides.responder().send().encrypt(say.apply(5))))), say.apply(5));
    }

    @Test
    @DisplayName("restoreTransport refuses a key that is not 32 bytes and a nonce that is negative or spent")
    void restoreRefuses() {
        TransportSnapshot valid = ok(transport().initiator().snapshot());
        java.util.function.BiFunction<byte[], BigInteger, CipherStateSnapshot> cs =
                (k, n) -> new CipherStateSnapshot(k, n);
        fails(Noise.restoreTransport(new TransportSnapshot(cs.apply(new byte[31], valid.send().nonce()), valid.receive())), Failure.BadKey);
        fails(Noise.restoreTransport(new TransportSnapshot(valid.send(), cs.apply(new byte[33], valid.receive().nonce()))), Failure.BadKey);
        fails(Noise.restoreTransport(new TransportSnapshot(cs.apply(valid.send().key(), BigInteger.ONE.negate()), valid.receive())), Failure.BadNonce);
        BigInteger max = BigInteger.TWO.pow(64);
        fails(Noise.restoreTransport(new TransportSnapshot(valid.send(), cs.apply(valid.receive().key(), max.subtract(BigInteger.ONE)))), Failure.BadNonce);
        expect(Noise.restoreTransport(new TransportSnapshot(valid.send(), cs.apply(valid.receive().key(), max.subtract(BigInteger.TWO)))).isSuccess()).toBe(true);
    }

    @Test
    @DisplayName("a transport whose cipher failed has no snapshot")
    void failedNoSnapshot() {
        Pair sides = transport();
        fails(sides.responder().receive().decrypt(flip(ok(sides.initiator().send().encrypt(text("x"))), 0)), Failure.BadMessage);
        fails(sides.responder().snapshot(), Failure.WrongStep);
    }

    @Test
    @DisplayName("a transport whose nonce reaches MAX_NONCE refuses snapshot so restoreTransport never sees BadNonce")
    void maxNonce() {
        TransportSnapshot valid = ok(transport().initiator().snapshot());
        BigInteger lastNonce = BigInteger.TWO.pow(64).subtract(BigInteger.TWO);
        Transport sender = ok(Noise.restoreTransport(new TransportSnapshot(
                new CipherStateSnapshot(valid.send().key(), lastNonce),
                new CipherStateSnapshot(valid.receive().key(), BigInteger.ZERO))));
        Transport receiver = ok(Noise.restoreTransport(new TransportSnapshot(
                new CipherStateSnapshot(valid.receive().key(), BigInteger.ZERO),
                new CipherStateSnapshot(valid.send().key(), lastNonce))));
        byte[] sealed = ok(sender.send().encrypt(text("final")));
        fails(sender.snapshot(), Failure.WrongStep);
        fails(sender.send().encrypt(text("too-late")), Failure.WrongStep);

        eq(ok(receiver.receive().decrypt(sealed)), text("final"));
        fails(receiver.snapshot(), Failure.WrongStep);
    }

    @Test
    @DisplayName("encrypt and decrypt return plain Uint8Arrays across empty, small, and max-size payloads")
    void plainArrays() {
        Pair sides = transport();
        for (int size : new int[] {0, 1, 1024, 65_519}) {
            byte[] payload = new byte[size];
            for (int i = 0; i < size; i++) payload[i] = (byte) (i & 0xff);
            byte[] sealed = ok(sides.initiator().send().encrypt(payload));
            expect(sealed.length).toBe(size + 16);
            byte[] opened = ok(sides.responder().receive().decrypt(sealed));
            eq(opened, payload);
        }
    }
}
