package effect4j.schema;

import effect4j.Schema;
import effect4j.Tagged;
import java.util.function.Function;

/** Value produced by {@code Schema.taggedError(...)}: a Throwable with a {@code _tag} and ordered fields. */
public class TaggedErr extends RuntimeException implements Tagged, Schema.Codec {
    private final String tag;
    private final Rec rec;
    private final Function<Rec, String> message;

    public TaggedErr(String tag, Rec rec, Function<Rec, String> message) {
        super(null, rec.get("cause") instanceof Throwable t ? t : null);
        this.tag = tag;
        this.rec = rec;
        this.message = message;
    }

    @Override
    public String _tag() {
        return tag;
    }

    /** All fields including {@code _tag}. */
    public Rec rec() {
        return rec;
    }

    @Override
    public Rec toRec() {
        return rec;
    }

    public Object get(String key) {
        return rec.get(key);
    }

    @Override
    public String getMessage() {
        if (message != null) {
            return message.apply(rec);
        }
        return rec.get("message") instanceof String s ? s : tag;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TaggedErr t && t.tag.equals(tag) && t.rec.equals(rec);
    }

    @Override
    public int hashCode() {
        return rec.hashCode();
    }
}
