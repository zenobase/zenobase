package com.zenobase.common;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class UriBuilder {

	private final StringBuilder uri;

	public UriBuilder(String uri) {
		this.uri = new StringBuilder(uri);
	}

	public UriBuilder addParameter(String param, String value) {
		uri.append(uri.indexOf("?") < 0 ? '?' : '&')
			.append(encode(param))
			.append('=')
			.append(encode(value));
		return this;
	}

	public String build() {
		return uri.toString();
	}

	private static String encode(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~");
	}
}
