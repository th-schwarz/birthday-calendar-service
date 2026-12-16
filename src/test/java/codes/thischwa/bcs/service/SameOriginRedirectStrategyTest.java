package codes.thischwa.bcs.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import org.apache.http.HttpVersion;
import org.apache.http.ProtocolException;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.message.BasicHttpRequest;
import org.apache.http.message.BasicHttpResponse;
import org.apache.http.message.BasicStatusLine;
import org.junit.jupiter.api.Test;

class SameOriginRedirectStrategyTest {

  private final SameOriginRedirectStrategy strategy = new SameOriginRedirectStrategy();

  @Test
  void allowsRedirectToSameOrigin() throws Exception {
    URI location = strategy.getLocationURI(request("GET"), response("https://example.com/next"), context());

    assertEquals(URI.create("https://example.com/next"), location);
  }

  @Test
  void allowsRelativeRedirectOnSameOrigin() throws Exception {
    URI location = strategy.getLocationURI(request("GET"), response("/next"), context());

    assertEquals(URI.create("https://example.com:443/next"), location);
  }

  @Test
  void rejectsRedirectToAnotherHost() {
    assertThrows(ProtocolException.class, () -> strategy.getLocationURI(request("GET"),
        response("https://other.example/next"), context()));
  }

  @Test
  void rejectsHttpsDowngrade() {
    assertThrows(ProtocolException.class, () -> strategy.getLocationURI(request("GET"),
        response("http://example.com/next"), context()));
  }

  @Test
  void allowsHttpToHttpsUpgradeOnStandardTlsPort() throws Exception {
    SameOriginRedirectStrategy.checkSameOrigin("http", "example.com", 80,
        URI.create("https://example.com/next"));
  }

  @Test
  void rejectsHttpToHttpsUpgradeOnUnrelatedPort() {
    assertThrows(ProtocolException.class, () -> SameOriginRedirectStrategy.checkSameOrigin("http",
        "example.com", 80, URI.create("https://example.com:8443/next")));
  }

  @Test
  void preservesWebDavMethodRedirects() throws Exception {
    HttpUriRequest redirect = strategy.getRedirect(request("PROPFIND"),
        response("https://example.com/next"), context());

    assertEquals("PROPFIND", redirect.getMethod());
  }

  private static BasicHttpRequest request(String method) {
    return new BasicHttpRequest(method, "https://example.com/start");
  }

  private static BasicHttpResponse response(String location) {
    BasicHttpResponse response = new BasicHttpResponse(new BasicStatusLine(HttpVersion.HTTP_1_1, 302, "Found"));
    response.setHeader("Location", location);
    return response;
  }

  private static HttpClientContext context() {
    HttpClientContext context = HttpClientContext.create();
    context.setTargetHost(new org.apache.http.HttpHost("example.com", 443, "https"));
    return context;
  }
}