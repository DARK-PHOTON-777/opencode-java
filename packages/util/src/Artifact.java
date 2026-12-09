package opencode.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Upstream artifact.ts. */
public final class Artifact {
    private Artifact() {}

    /** How the app shows a file, from its extension (`ArtifactKind`). toString() is the upstream string. */
    public enum ArtifactKind {
        image, svg, audio, video, pdf, html, markdown, mermaid, table, font, document, spreadsheet, presentation, text
    }

    private static final Map<String, ArtifactKind> officeKinds = Map.of(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", ArtifactKind.document,
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ArtifactKind.spreadsheet,
        "application/vnd.openxmlformats-officedocument.presentationml.presentation", ArtifactKind.presentation);

    private static final Map<String, String> mimes = buildMimes();

    private static Map<String, String> buildMimes() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("png", "image/png");
        m.put("jpg", "image/jpeg");
        m.put("jpeg", "image/jpeg");
        m.put("gif", "image/gif");
        m.put("webp", "image/webp");
        m.put("avif", "image/avif");
        m.put("bmp", "image/bmp");
        m.put("ico", "image/x-icon");
        m.put("tif", "image/tiff");
        m.put("tiff", "image/tiff");
        m.put("heic", "image/heic");
        m.put("svg", "image/svg+xml");
        m.put("mp3", "audio/mpeg");
        m.put("wav", "audio/wav");
        m.put("ogg", "audio/ogg");
        m.put("oga", "audio/ogg");
        m.put("m4a", "audio/mp4");
        m.put("aac", "audio/aac");
        m.put("flac", "audio/flac");
        m.put("opus", "audio/ogg");
        m.put("weba", "audio/webm");
        m.put("mp4", "video/mp4");
        m.put("m4v", "video/mp4");
        m.put("webm", "video/webm");
        m.put("mov", "video/quicktime");
        m.put("ogv", "video/ogg");
        m.put("mkv", "video/x-matroska");
        m.put("pdf", "application/pdf");
        m.put("html", "text/html");
        m.put("htm", "text/html");
        m.put("md", "text/markdown");
        m.put("markdown", "text/markdown");
        m.put("mdx", "text/markdown");
        m.put("mmd", "text/vnd.mermaid");
        m.put("mermaid", "text/vnd.mermaid");
        m.put("csv", "text/csv");
        m.put("tsv", "text/tab-separated-values");
        m.put("ttf", "font/ttf");
        m.put("otf", "font/otf");
        m.put("woff", "font/woff");
        m.put("woff2", "font/woff2");
        m.put("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        m.put("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        m.put("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        return m;
    }

    private static String artifactExtension(String path) {
        String[] parts = path.split("[\\\\/]", -1);
        String name = parts[parts.length - 1];
        int index = name.lastIndexOf('.');
        if (index <= 0) return "";
        return name.substring(index + 1).toLowerCase();
    }

    public static Optional<String> artifactMime(String path) {
        return Optional.ofNullable(mimes.get(artifactExtension(path)));
    }

    public static ArtifactKind artifactKind(String path) {
        String mime = artifactMime(path).orElse(null);
        if (mime == null) return ArtifactKind.text;
        if (mime.equals("image/svg+xml")) return ArtifactKind.svg;
        if (mime.equals("application/pdf")) return ArtifactKind.pdf;
        if (mime.equals("text/html")) return ArtifactKind.html;
        if (mime.equals("text/markdown")) return ArtifactKind.markdown;
        if (mime.equals("text/vnd.mermaid")) return ArtifactKind.mermaid;
        if (mime.equals("text/csv") || mime.equals("text/tab-separated-values")) return ArtifactKind.table;
        if (mime.startsWith("image/")) return ArtifactKind.image;
        if (mime.startsWith("audio/")) return ArtifactKind.audio;
        if (mime.startsWith("font/")) return ArtifactKind.font;
        return officeKinds.getOrDefault(mime, ArtifactKind.video);
    }
}
