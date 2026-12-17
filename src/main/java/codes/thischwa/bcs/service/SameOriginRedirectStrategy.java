package codes.thischwa.bcs.service;

import com.github.sardine.impl.SardineRedirectStrategy;
import java.net.URI;
import java.util.Locale;
import org.apache.http.HttpHost;
import org.apache.http.HttpRequest;
import org.apache.http.HttpResponse;
import org.apache.http.ProtocolException;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.protocol.HttpContext;

/**
 * Redirect strategy which keeps the WebDAV support of {@link SardineRedirectStrategy}, but only follows
 * redirects to the same host and effective port, except that an http-to-https upgrade may use the
 * standard TLS port. A downgrade from https to http is rejected, so credentials are never sent to a
 * foreign or unencrypted target.
 */
class SameOriginRedirectStrategy extends SardineRedirectStrategy {

  @Override
  public URI getLocationURI(HttpRequest request, HttpResponse response, HttpContext context)
      throws ProtocolException {
    URI location = super.getLocationURI(request, response, context);
    URI source;
    try {
      source = URI.create(request.getRequestLine().getUri());
    } catch (IllegalArgumentException e) {
      throw new ProtocolException("Invalid source URI for redirect", e);
    }
    String sourceScheme = null;
    String sourceHost = null;
    int sourcePort = -1;
    if (source.isAbsolute()) {
      sourceScheme = source.getScheme();
      sourceHost = source.getHost();
      sourcePort = source.getPort();
    } else {
      HttpHost target = HttpClientContext.adapt(context).getTargetHost();
      if (target != null) {
        sourceScheme = target.getSchemeName();
        sourceHost = target.getHostName();
        sourcePort = target.getPort();
      }
    }
    if (sourceScheme == null || sourceHost == null) {
      throw new ProtocolException("Cannot determine redirect source origin");
    }
    checkSameOrigin(sourceScheme, sourceHost, sourcePort, location);
    return location;
  }

  static void checkSameOrigin(String sourceScheme, String sourceHost, int sourcePort, URI location)
      throws ProtocolException {
    String targetScheme = location.getScheme() == null ? "" : location.getScheme().toLowerCase(Locale.ROOT);
    String scheme = sourceScheme.toLowerCase(Locale.ROOT);
    if (!(isHttp(scheme) || isHttps(scheme))
        || !(isHttp(targetScheme) || isHttps(targetScheme))) {
      throw new ProtocolException("Redirect to an unsupported scheme rejected: " + location);
    }
    if (isHttps(scheme) && !isHttps(targetScheme)) {
      throw new ProtocolException("Redirect from https to " + targetScheme + " rejected: " + location);
    }
    if (location.getUserInfo() != null || location.getHost() == null
        || !location.getHost().equalsIgnoreCase(sourceHost)) {
      throw new ProtocolException("Redirect to a foreign host rejected: " + location);
    }
    int targetPort = effectivePort(targetScheme, location.getPort());
    int sourcePortEffective = effectivePort(scheme, sourcePort);
    if (targetScheme.equals(scheme) && targetPort != sourcePortEffective) {
      throw new ProtocolException("Redirect to a foreign port rejected: " + location);
    }
    if (isHttp(scheme) && isHttps(targetScheme)
        && targetPort != 443 && targetPort != sourcePortEffective) {
      throw new ProtocolException("Redirect to a foreign port rejected: " + location);
    }
  }

  private static int effectivePort(String scheme, int port) {
    if (port != -1) {
      return port;
    }
    return isHttps(scheme) ? 443 : 80;
  }

  private static boolean isHttp(String scheme) {
    return "http".equals(scheme);
  }

  private static boolean isHttps(String scheme) {
    return "https".equals(scheme);
  }
}