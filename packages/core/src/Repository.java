package opencode.core;

import effect4j.Tagged;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Upstream namespace {@code Repository}. {@code protocol} is null when absent. */
public final class Repository {
    private Repository() {}

    public sealed interface Reference permits RemoteReference, FileReference {
        String host();
        String path();
        List<String> segments();
        String repo();
        String remote();
        String label();
        String protocol();
    }

    public record RemoteReference(String host, String path, List<String> segments, String repo, String remote, String label, String protocol)
        implements Reference {}

    /** host is "file" and protocol is "file:". */
    public record FileReference(String host, String path, List<String> segments, String repo, String remote, String label, String protocol)
        implements Reference {}

    public static final class InvalidReferenceError extends RuntimeException implements Tagged {
        public final String repository;

        public InvalidReferenceError(String repository, String message) {
            super(message);
            this.repository = repository;
        }

        @Override
        public String _tag() {
            return "RepositoryInvalidReferenceError";
        }
    }

    public static final class UnsupportedLocalRepositoryError extends RuntimeException implements Tagged {
        public final String repository;

        public UnsupportedLocalRepositoryError(String repository, String message) {
            super(message);
            this.repository = repository;
        }

        @Override
        public String _tag() {
            return "RepositoryUnsupportedLocalRepositoryError";
        }
    }

    public static final class InvalidBranchError extends RuntimeException implements Tagged {
        public final String branch;

        public InvalidBranchError(String branch, String message) {
            super(message);
            this.branch = branch;
        }

        @Override
        public String _tag() {
            return "RepositoryInvalidBranchError";
        }
    }

    private static final Pattern GITHUB_PREFIXED = Pattern.compile("^github:([^/\\s]+)/([^/\\s]+)$");
    private static final Pattern SCP = Pattern.compile("^(?:[^@/\\s]+@)?([^:/\\s]+):(.+)$", Pattern.DOTALL);
    private static final Pattern BRANCH = Pattern.compile("^[A-Za-z0-9/_.-]+$");
    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*):(.*)$", Pattern.DOTALL);

    /** Returns null when the input is not a usable reference (upstream undefined). */
    public static Reference parse(String input) {
        String cleaned = normalizeInput(input);
        if (cleaned.isEmpty()) return null;

        Matcher gh = GITHUB_PREFIXED.matcher(cleaned);
        if (gh.find()) return buildRemote("github.com", List.of(gh.group(1), gh.group(2)), null, null);

        if (!cleaned.contains("://")) {
            Matcher scp = SCP.matcher(cleaned);
            if (scp.find()) return buildRemote(scp.group(1), parts(scp.group(2)), cleaned, null);

            List<String> direct = parts(cleaned);
            if (direct.size() >= 2 && hostLike(direct.get(0)))
                return buildRemote(direct.get(0), direct.subList(1, direct.size()), null, null);
            if (direct.size() == 2) return buildRemote("github.com", direct, null, null);
        }

        Url url = Url.parse(cleaned);
        if (url == null) return null;
        if (url.protocol.equals("file:")) return buildFile(url, cleaned);
        List<String> segments = parts(url.pathname);
        return buildRemote(
            url.host,
            segments,
            url.host.equals("github.com") ? githubRemote(String.join("/", segments)) : cleaned,
            url.protocol);
    }

    public static RemoteReference parseRemote(String input) {
        Reference reference = parse(input);
        if (reference == null) {
            throw new InvalidReferenceError(
                input, "Repository must be a git URL, host/path reference, or GitHub owner/repo shorthand");
        }
        if (!isRemote(reference)) {
            throw new UnsupportedLocalRepositoryError(input, "Local file repositories are not supported");
        }
        return (RemoteReference) reference;
    }

    public static void validateBranch(String branch) {
        if (BRANCH.matcher(branch).find() && !branch.startsWith("-") && !branch.contains("..")) return;
        throw new InvalidBranchError(
            branch,
            "Branch must contain only alphanumeric characters, /, _, ., and -, and cannot start with - or contain ..");
    }

    public static boolean isFile(Reference reference) {
        return "file:".equals(reference.protocol());
    }

    public static boolean isRemote(Reference reference) {
        return !isFile(reference);
    }

    /**
     * Checkouts are keyed by remote and branch: a branch-specific reference gets its own directory so branchless
     * refreshes can never move it. The branch is percent-encoded because valid branch names may contain `/`.
     */
    public static String cachePath(String root, Reference reference) {
        return cachePath(root, reference, null);
    }

    public static String cachePath(String root, Reference reference, String branch) {
        List<String> all = new ArrayList<>();
        all.addAll(Arrays.asList(reference.host().split(":", -1)));
        all.addAll(reference.segments());
        String base = Path.of(root, all.toArray(new String[0])).toString();
        return branch != null && !branch.isEmpty() ? base + "@" + encodeURIComponent(branch) : base;
    }

    public static String cacheIdentity(Reference reference) {
        return reference.host() + "/" + reference.path();
    }

    public static boolean same(Reference left, Reference right) {
        return cacheIdentity(left).equals(cacheIdentity(right));
    }

    private static String encodeURIComponent(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8)
            .replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~");
    }

    private static String normalizeInput(String input) {
        return input.strip().replaceFirst("^git\\+", "").replaceFirst("#.*$", "").replaceFirst("/+$", "");
    }

    private static String trimGitSuffix(String input) {
        return input.replaceFirst("\\.git$", "");
    }

    private static List<String> parts(String input) {
        List<String> out = new ArrayList<>();
        for (String item : input.split("/", -1)) {
            String t = trimGitSuffix(item.strip());
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    // cachePath makes each `:`-separated host part a directory.
    private static boolean safeHost(String input) {
        if (input.isEmpty() || input.startsWith("-")) return false;
        for (String p : input.split(":", -1)) if (!safeSegment(p)) return false;
        return true;
    }

    private static boolean safeSegment(String input) {
        if (input.equals(".") || input.equals("..") || input.contains(":")) return false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isWhitespace(c) || c == '﻿' || c == ' ' || c == '/' || c == '\\') return false;
        }
        return true;
    }

    private static boolean hostLike(String input) {
        return input.contains(".") || input.contains(":") || input.equals("localhost");
    }

    private static String withSlash(String input) {
        return input.endsWith("/") ? input : input + "/";
    }

    private static String githubRemote(String pathname) {
        String base = System.getenv("OPENCODE_REPO_CLONE_GITHUB_BASE_URL");
        if (base == null || base.isEmpty()) return "https://github.com/" + pathname + ".git";
        return URI.create(withSlash(base)).resolve(pathname + ".git").toString();
    }

    private static Reference buildRemote(String host, List<String> rawSegments, String remote, String protocol) {
        List<String> segments = new ArrayList<>();
        for (String s : rawSegments) {
            String t = trimGitSuffix(s);
            if (!t.isEmpty()) segments.add(t);
        }
        if (!safeHost(host) || segments.isEmpty()) return null;
        for (String s : segments) if (!safeSegment(s)) return null;
        String repositoryPath = String.join("/", segments);
        String h = host.toLowerCase();
        return new RemoteReference(
            h,
            repositoryPath,
            List.copyOf(segments),
            segments.get(segments.size() - 1),
            remote != null ? remote : (h.equals("github.com") ? githubRemote(repositoryPath) : "https://" + h + "/" + repositoryPath + ".git"),
            h.equals("github.com") && segments.size() == 2 ? repositoryPath : h + "/" + repositoryPath,
            protocol);
    }

    private static Reference buildFile(Url url, String remote) {
        String filePath;
        try {
            filePath = Path.of(URLDecoder.decode(url.pathname.replace("+", "%2B"), StandardCharsets.UTF_8)).normalize().toString();
        } catch (RuntimeException e) {
            return null;
        }
        List<String> segments = new ArrayList<>();
        for (String s : filePath.split("[\\\\/]+")) if (!s.isEmpty()) segments.add(s);
        if (segments.isEmpty()) return null;
        List<String> mapped = new ArrayList<>();
        for (String s : segments) mapped.add(s.replaceFirst(":$", ""));
        return new FileReference(
            "file", filePath, List.copyOf(mapped), trimGitSuffix(segments.get(segments.size() - 1)), remote, filePath, "file:");
    }

    /** Minimal WHATWG-style URL: protocol, host (with port), pathname. */
    private record Url(String protocol, String host, String pathname) {
        static Url parse(String s) {
            Matcher m = SCHEME.matcher(s);
            if (!m.find()) return null;
            String scheme = m.group(1).toLowerCase();
            String rest = m.group(2);
            if (!rest.startsWith("//") && !rest.startsWith("\\\\")) {
                // no authority (e.g. mailto:x): host is empty
                if (scheme.equals("file")) return null;
                return new Url(scheme + ":", "", stripQuery(rest));
            }
            rest = rest.substring(2);
            int end = rest.length();
            for (int i = 0; i < rest.length(); i++) {
                char c = rest.charAt(i);
                if (c == '/' || c == '?' || c == '#') {
                    end = i;
                    break;
                }
            }
            String authority = rest.substring(0, end);
            String path = stripQuery(rest.substring(end));
            int at = authority.lastIndexOf('@');
            String hostport = at >= 0 ? authority.substring(at + 1) : authority;
            String host = hostport;
            if (host.contains("%")) {
                try {
                    host = URLDecoder.decode(host.replace("+", "%2B"), StandardCharsets.UTF_8);
                } catch (RuntimeException e) {
                    return null;
                }
            }
            host = host.toLowerCase();
            Map<String, String> defaults = Map.of("http", "80", "https", "443", "ftp", "21", "ws", "80", "wss", "443");
            int colon = host.lastIndexOf(':');
            if (colon >= 0 && !host.endsWith("]")) {
                String port = host.substring(colon + 1);
                if (!port.matches("\\d*")) return null;
                if (port.isEmpty() || port.equals(defaults.get(scheme))) host = host.substring(0, colon);
            }
            if (scheme.equals("file")) {
                if (!host.isEmpty() && !host.equals("localhost")) return null;
                return new Url("file:", "", path.isEmpty() ? "/" : path);
            }
            boolean special = defaults.containsKey(scheme);
            if (special && host.isEmpty()) return null;
            if (special && path.isEmpty()) path = "/";
            return new Url(scheme + ":", host, path);
        }

        private static String stripQuery(String p) {
            int q = p.length();
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c == '?' || c == '#') {
                    q = i;
                    break;
                }
            }
            return p.substring(0, q);
        }
    }
}
