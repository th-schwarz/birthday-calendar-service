package codes.thischwa.bcs.service;

import codes.thischwa.bcs.conf.DavConf;
import com.github.sardine.Sardine;
import com.github.sardine.impl.SardineImpl;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.message.BasicHeader;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

/**
 * SardineInitializer is responsible for initializing and managing a Sardine client
 * specific to the DAV integration. It handles authentication using credentials provided
 * in the DavConf configuration and provides functionalities for verifying access to
 * the base URL of the DAV server.
 *
 * <p>The class is designed as a Spring component with the prototype scope, creating a new instance
 * for every usage.
 *
 * <p>Features include:
 * <ul>
 * <li>Initialization of a custom Sardine client with a limited, same-origin redirect strategy.
 * <li>Verification of access to the base URL with retry logic.
 * </ul>
 */
@Component
@Scope("prototype")
@Slf4j
public class SardineInitializer {

  @Getter
  private final Sardine sardine;

  private final SardineImpl sardineImpl;

  private final DavConf davConf;

  /**
   * Constructs a new SardineInitializer with the given DAV configuration.
   *
   * <p>This constructor initializes the Sardine client using the provided credentials
   * from the DavConf instance for DAV integration.
   *
   * @param davConf The DAV configuration object containing user credentials and other settings.
   */
  public SardineInitializer(DavConf davConf) {
    this.davConf = davConf;
    if (isInsecure(davConf.baseUrl())) {
      log.warn("DAV base URL uses unencrypted HTTP; credentials will be sent in plain text: {}",
          davConf.baseUrl());
    }
    this.sardineImpl = CustomFactory.begin(davConf.user(), davConf.password());
    this.sardine = sardineImpl;
  }

  static boolean isInsecure(String baseUrl) {
    URI uri = URI.create(baseUrl);
    if (!"http".equalsIgnoreCase(uri.getScheme())) {
      return false;
    }
    String host = uri.getHost();
    if (host == null) {
      return true;
    }
    if (host.startsWith("[") && host.endsWith("]")) {
      host = host.substring(1, host.length() - 1);
    }
    return !"localhost".equalsIgnoreCase(host) && !"127.0.0.1".equals(host) && !"::1".equals(host);
  }

  /**
   * Creates a DAV resource only if the target URL does not already exist.
   *
   * @param url target resource URL
   * @param data resource content
   * @param contentType content type of the resource
   * @throws IOException if the upload fails or the resource already exists
   */
  public void createIfAbsent(String url, byte[] data, String contentType) throws IOException {
    sardineImpl.put(url, new ByteArrayEntity(data), List.of(
        new BasicHeader("Content-Type", contentType),
        new BasicHeader("If-None-Match", "*")));
  }

  /**
   * Checks whether the base URL configured in the DAV configuration is accessible.
   *
   * <p>The method attempts to verify access to the base URL by making requests using the Sardine client.
   * It uses the retry mechanism defined in the configuration, with a specified number of retries
   * and delays between attempts. If the base URL is accessible, the method returns true. If all
   * retries fail or the thread is interrupted, the method returns false.
   *
   * @return true if the base URL is accessible within the defined retry attempts, false otherwise.
   */
  public boolean canAccessBaseUrl() {
    for (int i = 0; i < davConf.maxRetries(); i++) {
      try {
        if (sardine.exists(davConf.baseUrl())) {
          return true;
        }
      } catch (IOException e) {
        log.warn("Error while checking access to {} (attempts: {}/{}): {}", davConf.baseUrl(),
            i + 1, davConf.maxRetries(), e.getMessage());
      }
      try {
        Thread.sleep(davConf.getRetryDelayInMillis());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  /**
   * Ensures that the base URL configured in the DAV configuration is accessible.
   *
   * @throws IllegalStateException if the base URL is not accessible within the defined retry attempts.
   */
  public void requireAccess() {
    if (!canAccessBaseUrl()) {
      log.error("Access to {} timed out after {} attempts.", davConf.baseUrl(), davConf.maxRetries());
      throw new IllegalStateException("Access to " + davConf.baseUrl() + " timed out.");
    }
  }

  /**
   * Releases the resources of the underlying Sardine client.
   */
  public void close() {
    try {
      sardine.shutdown();
    } catch (IOException e) {
      log.warn("Error while shutting down the DAV client: {}", e.getMessage());
    }
  }

  private static class CustomFactory {
    private static final int MAX_REDIRECTS = 3;

    static SardineImpl begin(String username, String password) {
      HttpClientBuilder builder = HttpClientBuilder.create();

      // Limit redirects per request and allow only redirects to the same origin
      builder.setDefaultRequestConfig(RequestConfig.custom().setMaxRedirects(MAX_REDIRECTS).build());
      builder.setRedirectStrategy(new SameOriginRedirectStrategy());

      return new SardineImpl(builder, username, password);
    }
  }
}
