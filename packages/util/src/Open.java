package opencode.util;

import java.awt.Desktop;
import java.net.URI;
import java.util.concurrent.CompletableFuture;

/** Port of util/src/open.ts (the {@code open} npm package maps to Desktop.browse / xdg-open / open / start). */
public final class Open {
  private Open() {}

  public static CompletableFuture<Void> openUrl(String input) {
    URI url = null;
    try {
      URI u = new URI(input);
      if (u.getScheme() != null) url = u;
    } catch (Exception ignored) {
    }
    String scheme = url == null ? null : url.getScheme().toLowerCase();
    if (url == null
        || !("http".equals(scheme) || "https".equals(scheme))
        || url.getHost() == null)
      return CompletableFuture.failedFuture(
          new RuntimeException("Only http and https links can be opened in the browser: " + input));
    return open(url.toString());
  }

  public static CompletableFuture<Void> openPath(String path) {
    return open(path);
  }

  private static CompletableFuture<Void> open(String target) {
    return CompletableFuture.runAsync(() -> {
      try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)
            && target.matches("(?i)^https?://.*")) {
          Desktop.getDesktop().browse(new URI(target));
          return;
        }
        String os = System.getProperty("os.name", "").toLowerCase();
        String[] cmd = os.contains("win")
            ? new String[] {"cmd", "/c", "start", "", target}
            : os.contains("mac") ? new String[] {"open", target} : new String[] {"xdg-open", target};
        new ProcessBuilder(cmd).redirectErrorStream(true).start();
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    });
  }
}
