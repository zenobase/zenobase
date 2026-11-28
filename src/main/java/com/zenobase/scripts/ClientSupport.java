package com.zenobase.scripts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.helidon.http.HeaderNames;
import io.helidon.http.Method;
import io.helidon.webclient.api.HttpClientResponse;
import io.helidon.webclient.api.WebClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Option;

public abstract class ClientSupport implements Callable<Integer> {

	private static final Path TOKEN_FILE = Path.of(System.getProperty("user.home"), ".zeno", "token");
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final WebClient client = WebClient.create();

	@Option(names = "--host", defaultValue = "https://api.zenobase.com", description = "API host")
	protected String host;

	private String token;

	protected ObjectNode get(String uri) throws IOException {
		try (var response = request(Method.GET, uri)) {
			return (ObjectNode) MAPPER.readTree(response.as(byte[].class));
		}
	}

	protected int delete(String uri) {
		try (var response = request(Method.DELETE, uri)) {
			return response.status().code();
		}
	}

	private HttpClientResponse request(Method method, String uri) {
		return client
			.method(method)
			.uri(uri)
			.header(HeaderNames.AUTHORIZATION, "Bearer " + token)
			.request();
	}

	@Override
	public Integer call() throws Exception {
		if (Files.exists(TOKEN_FILE)) {
			token = Files.readString(TOKEN_FILE).strip();
		}
		if (token == null || token.isBlank()) {
			System.err.printf("Save your API token to %s%n", TOKEN_FILE);
			return 1;
		}
		doRun();
		return 0;
	}

	protected abstract void doRun() throws IOException;
}
