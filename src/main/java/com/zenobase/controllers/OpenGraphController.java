package com.zenobase.controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.io.OpenGraph;
import com.zenobase.io.PublicAddressPolicy;
import io.helidon.common.media.type.ParserMode;
import io.helidon.http.HttpMediaType;
import io.helidon.http.Status;
import io.helidon.webclient.api.DnsAddressLookup;
import io.helidon.webclient.api.HttpClientResponse;
import io.helidon.webclient.api.WebClient;
import io.helidon.webclient.api.WebClientCookieManager;
import io.helidon.webclient.spi.DnsResolver;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Fetches the title of a web page on behalf of signed-in users. Connections are only made to public addresses: the
 * check happens in the DNS resolver, so it applies to every redirect and to the address actually connected to. Only
 * the start of an HTML response is read (the title lives in the head), and the whole exchange has a deadline.
 */
public class OpenGraphController extends ControllerSupport {

	private static final Logger logger = LoggerFactory.getLogger(OpenGraphController.class);

	private static final Duration TIMEOUT = Duration.ofSeconds(5);
	private static final int MAX_REDIRECTS = 5;
	private static final long DEADLINE_SECONDS = 10;
	private static final int MAX_BYTES = 512 * 1024;
	private static final Set<String> HTML_TYPES = Set.of("text/html", "application/xhtml+xml");

	/** Runs each fetch on its own virtual thread, so the deadline can interrupt it (which closes the socket). */
	private static final ExecutorService FETCHER = Executors.newVirtualThreadPerTaskExecutor();

	private final DnsResolver resolver;

	@Inject
	public OpenGraphController(AuthorizationContext security, PublicAddressPolicy policy) {
		super(security);
		this.resolver = new PublicDnsResolver(policy);
	}

	/** A client per fetch, so cookies set during one fetch's redirects never reach another's. */
	private WebClient newClient() {
		return WebClient.builder()
			.dnsResolver(resolver)
			.shareConnectionCache(false)
			.connectTimeout(TIMEOUT)
			.readTimeout(TIMEOUT)
			.maxRedirects(MAX_REDIRECTS)
			.keepAlive(false)
			.mediaTypeParserMode(ParserMode.RELAXED)
			.cookieManager(WebClientCookieManager.create(cookies -> cookies.automaticStoreEnabled(true)))
			.build();
	}

	public void get(ServerRequest req, ServerResponse res) {
		requireFirstParty(requireAuthorization(req));
		String url = req.query().first("url").orElse(null);
		if (url == null) {
			throw ResponseStatusException.badRequest("URL is required");
		}
		get(res, url.contains("://") ? url : "https://" + url);
	}

	private void get(ServerResponse res, String url) {
		if (!isValid(url)) {
			throw ResponseStatusException.badRequest("Invalid URL: " + url);
		}
		var logContext = MDC.getCopyOfContextMap();
		Future<JsonNode> fetch = FETCHER.submit(() -> {
			if (logContext != null) {
				MDC.setContextMap(logContext);
			}
			return fetch(url);
		});
		JsonNode json;
		try {
			json = fetch.get(DEADLINE_SECONDS, TimeUnit.SECONDS);
		} catch (ExecutionException e) {
			if (e.getCause() instanceof ResponseStatusException status) {
				throw status;
			}
			throw ResponseStatusException.badRequest("Couldn't retrieve resource: " + url);
		} catch (TimeoutException | InterruptedException e) {
			fetch.cancel(true);
			if (e instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			throw ResponseStatusException.badRequest("Couldn't retrieve resource: " + url);
		}
		sendOk(res, json);
	}

	/** Closing the response without reading the rest of the body drops the connection rather than draining it. */
	private JsonNode fetch(String url) throws IOException {
		try (HttpClientResponse response = newClient().get(url).request()) {
			if (response.status().code() != Status.OK_200.code()) {
				throw ResponseStatusException.badRequest("Couldn't retrieve resource: " + url);
			}
			if (!isHtml(response)) {
				throw ResponseStatusException.badRequest("Couldn't parse resource: " + url);
			}
			byte[] head = response.inputStream().readNBytes(MAX_BYTES);
			try {
				return OpenGraph.parse(url, new ByteArrayInputStream(head)).toJson();
			} catch (IOException e) {
				String message = "Couldn't parse resource: " + url;
				logger.warn(message);
				throw ResponseStatusException.badRequest(message);
			}
		}
	}

	/** A missing or unparseable Content-Type counts as HTML. */
	private static boolean isHtml(HttpClientResponse response) {
		Optional<HttpMediaType> type;
		try {
			type = response.headers().contentType();
		} catch (IllegalArgumentException e) {
			return true;
		}
		return type.map(t -> HTML_TYPES.contains(t.mediaType().text().toLowerCase(Locale.ROOT))).orElse(true);
	}

	private static boolean isValid(String url) {
		try {
			URI uri = URI.create(url);
			return (
				("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) &&
				uri.getHost() != null
			);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/** Refuses hosts with any non-public address; the client connects to the address returned here. */
	private record PublicDnsResolver(PublicAddressPolicy policy) implements DnsResolver {
		@Override
		public InetAddress resolveAddress(String host, DnsAddressLookup lookup) {
			try {
				InetAddress[] addresses = InetAddress.getAllByName(host);
				for (InetAddress address : addresses) {
					if (!policy.isAllowed(address)) {
						throw new UnknownHostException("Non-public address for " + host);
					}
				}
				InetAddress[] usable = lookup.filter(addresses);
				if (usable.length == 0) {
					throw new UnknownHostException("No usable address for " + host);
				}
				return usable[0];
			} catch (UnknownHostException e) {
				throw new UncheckedIOException(e);
			}
		}
	}
}
