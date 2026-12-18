package codes.thischwa.bcs.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SardineInitializerTest {

  @Test
  void testIsInsecure_OnlyWarnsForRemoteHttp() {
    assertFalse(SardineInitializer.isInsecure("https://example.com"));
    assertFalse(SardineInitializer.isInsecure("http://localhost:8080"));
    assertFalse(SardineInitializer.isInsecure("http://127.0.0.1:8080"));
    assertFalse(SardineInitializer.isInsecure("http://[::1]:8080"));
    assertTrue(SardineInitializer.isInsecure("http://example.com"));
  }
}