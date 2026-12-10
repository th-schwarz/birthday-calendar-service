package codes.thischwa.bcs.service;

import java.net.URI;
import java.net.URL;

/**
 * Utility class for performing network-related operations.
 */
public class NetUtil {

  private NetUtil() {
  }

  /**
   * Extracts the base URL from a given full URL.
   * The base URL includes the protocol, host, and optionally the port if it is explicitly defined
   * and not the default for the given protocol.
   *
   * @param url the full URL as a string from which the base URL is to be extracted
   * @return the base URL as a string
   * @throws IllegalArgumentException if the provided URL is invalid
   */
  public static String getBaseUrl(String url) {
    try {
      URI parsedUrl = URI.create(url);
      String protocol = parsedUrl.getScheme();
      String host = parsedUrl.getHost();
      int port = parsedUrl.getPort();
      if (protocol == null || host == null) {
        throw new IllegalArgumentException("URL must include a scheme and host");
      }
      protocol = protocol.toLowerCase(java.util.Locale.ROOT);

      // Only include port if it's explicitly specified and not the default for the protocol
      int defaultPort = switch (protocol) {
        case "http" -> 80;
        case "https" -> 443;
        default -> -1;
      };
      if (port != -1 && port != defaultPort) {
        return protocol + "://" + host + ":" + port;
      } else {
        return protocol + "://" + host;
      }
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Invalid URL: " + url, e);
    }
  }

  /**
   * Extracts the UUID from the provided URL's path. The method takes the last segment of the URL's
   * path, removes the file extension if present, and returns it as the UUID.
   *
   * @param inputUrl the URL object from which the UUID is to be extracted
   * @return the extracted UUID as a string
   */
  public static String extractUuId(URL inputUrl) {
    String path = inputUrl.getPath();
    String fileName = path.substring(path.lastIndexOf('/') + 1);
    if (fileName.contains(".")) {
      // Remove the file extension
      fileName = fileName.substring(0, fileName.lastIndexOf('.'));
    }
    return fileName;
  }
}
