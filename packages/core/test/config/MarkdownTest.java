package opencode.core.config;

import static effect4j.test.Expect.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ConfigMarkdown.parse */
class MarkdownTest {
    private static final String invalidYaml = """
---
description: Use when the user needs to crawl pages. Keywords: crawl, scrape
---
body""";

    @Test
    @DisplayName("recovers unquoted-colon frontmatter via the sanitize fallback")
    void sanitizeFallback() {
        Markdown.Matter parsed = Markdown.parse(invalidYaml);
        expect(parsed.data().get("description")).toBe("Use when the user needs to crawl pages. Keywords: crawl, scrape");
        expect(parsed.content().trim()).toBe("body");
    }

    @Test
    @DisplayName("recovers a frontmatter value that starts with a bracketed tag")
    void bracketedTag() {
        Markdown.Matter parsed = Markdown.parse("---\ndescription: [Team] Does a thing\ntools: [read, edit]\n---\nbody");
        expect(parsed.data().get("description")).toBe("[Team] Does a thing");
        expect(parsed.data().get("tools")).toEqual(List.of("read", "edit"));
    }

    @Test
    @DisplayName("preserves flow mappings and flow sequences when repairing another field")
    void flowMappings() {
        Markdown.Matter parsed = Markdown.parse("""
---
description: Review changes. Keywords: review, audit
model: { providerID: example, model: chat, variant: high }
tools: { edit: false }
metadata: { "opencode/autoinvoke": false }
permissions: [{ action: edit, resource: "*", effect: deny }]
---
body""");
        expect(parsed.data().get("description")).toBe("Review changes. Keywords: review, audit");
        expect(parsed.data().get("model")).toEqual(Map.of("providerID", "example", "model", "chat", "variant", "high"));
        expect(parsed.data().get("tools")).toEqual(Map.of("edit", false));
        expect(parsed.data().get("metadata")).toEqual(Map.of("opencode/autoinvoke", false));
        expect(parsed.data().get("permissions"))
                .toEqual(List.of(Map.of("action", "edit", "resource", "*", "effect", "deny")));
        expect(parsed.content().trim()).toBe("body");
    }

    @Test
    @DisplayName("preserves nested flow collections, quoted delimiters, and inline comments during repair")
    void nestedFlow() {
        Markdown.Matter parsed = Markdown.parse("""
---
description: Review changes. Keywords: review, audit
nested: [[read], [edit]]
tools: [read, edit] # comment: with colon
quoted: ["a]b", 'c''}d', don't]
---
body""");
        expect(parsed.data().get("description")).toBe("Review changes. Keywords: review, audit");
        expect(parsed.data().get("nested")).toEqual(List.of(List.of("read"), List.of("edit")));
        expect(parsed.data().get("tools")).toEqual(List.of("read", "edit"));
        expect(parsed.data().get("quoted")).toEqual(List.of("a]b", "c'}d", "don't"));
    }

    @Test
    @DisplayName("preserves multi-line flow collections while repairing fields before and after")
    void multiLineFlow() {
        Markdown.Matter parsed = Markdown.parse("""
---
description: Review changes. Keywords: review, audit
model: { providerID: example, # note: don't close } here
  model: chat,
  variant: high
} # trailing: comment
permissions: [{ action: edit,
resource: "*",
effect: deny }]
note: Remember: check tests
---
body""");
        expect(parsed.data().get("description")).toBe("Review changes. Keywords: review, audit");
        expect(parsed.data().get("model")).toEqual(Map.of("providerID", "example", "model", "chat", "variant", "high"));
        expect(parsed.data().get("permissions"))
                .toEqual(List.of(Map.of("action", "edit", "resource", "*", "effect", "deny")));
        expect(parsed.data().get("note")).toBe("Remember: check tests");
    }

    @Test
    @DisplayName("recovers leading bracketed and braced tags with colons or apostrophes")
    void leadingTags() {
        Markdown.Matter parsed = Markdown.parse("""
---
description: [Team: Core] Does a thing
summary: {Team} Review changes
owner: [User's] Follow up
model: { providerID: example, model: chat }
---
body""");
        expect(parsed.data().get("description")).toBe("[Team: Core] Does a thing");
        expect(parsed.data().get("summary")).toBe("{Team} Review changes");
        expect(parsed.data().get("owner")).toBe("[User's] Follow up");
        expect(parsed.data().get("model")).toEqual(Map.of("providerID", "example", "model", "chat"));
    }

    @Test
    @DisplayName("preserves flow collections with CRLF line endings during repair")
    void crlf() {
        Markdown.Matter parsed = Markdown.parse(
                "---\r\ndescription: Review changes. Keywords: review, audit\r\nmodel: { providerID: example, model: chat }\r\n---\r\nbody");
        expect(parsed.data().get("description")).toBe("Review changes. Keywords: review, audit");
        expect(parsed.data().get("model")).toEqual(Map.of("providerID", "example", "model", "chat"));
    }

    @Test
    @DisplayName("keeps block scalar headers with commented colons during repair")
    void blockScalar() {
        Markdown.Matter parsed = Markdown.parse("""
---
description: Review changes. Keywords: review, audit
prompt: |- # see: docs
  Review carefully.
---
body""");
        expect(parsed.data().get("description")).toBe("Review changes. Keywords: review, audit");
        expect(parsed.data().get("prompt")).toBe("Review carefully.");
    }

    @Test
    @DisplayName("still throws on unclosed or mismatched flow collections")
    void stillThrows() {
        expect(() -> Markdown.parse("---\nmodel: { providerID: example\n---\nbody")).toThrow();
        expect(() -> Markdown.parse("---\ndescription: [Tag} text\n---\nbody")).toThrow();
    }

    @Test
    @DisplayName("recovers the same content again after a previous failed parse")
    void recoversAfterFailure() {
        // gray-matter caches by content before parsing; a poisoned entry used to
        // make every later parse of the same text return silently without data.
        expect(() -> Markdown.parse("---\ndescription: [unclosed\n---\nbody")).toThrow();
        Markdown.Matter parsed = Markdown.parse(invalidYaml);
        expect(parsed.data().get("description")).toBe("Use when the user needs to crawl pages. Keywords: crawl, scrape");
    }

    @Test
    @DisplayName("keeps throwing for the same unparseable content on every call")
    void keepsThrowing() {
        String input = "---\ndescription: [unclosed\n---\nbody";
        expect(() -> Markdown.parse(input)).toThrow();
        expect(() -> Markdown.parse(input)).toThrow();
    }

    @Test
    @DisplayName("parses plain content without frontmatter")
    void plain() {
        Markdown.Matter parsed = Markdown.parse("just body");
        expect(parsed.content()).toBe("just body");
        expect(parsed.data()).toEqual(Map.of());
    }
}
