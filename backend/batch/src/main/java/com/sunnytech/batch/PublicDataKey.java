package com.sunnytech.batch;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

final class PublicDataKey {
  private PublicDataKey() {}

  static String encode(String key) {
    // A literal plus in a decoded portal key is data, not a form-encoded space.
    String raw = URLDecoder.decode(key.strip().replace("+", "%2B"), StandardCharsets.UTF_8);
    return URLEncoder.encode(raw, StandardCharsets.UTF_8);
  }
}
