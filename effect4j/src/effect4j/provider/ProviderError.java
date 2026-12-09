package effect4j.provider;

import effect4j.Tagged;

public record ProviderError(String tag, String message, Integer status) implements Tagged {
    @Override
    public String _tag() {
        return tag;
    }
}
