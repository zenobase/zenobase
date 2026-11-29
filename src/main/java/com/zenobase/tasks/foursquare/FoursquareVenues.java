package com.zenobase.tasks.foursquare;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.base.Preconditions;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.util.concurrent.RateLimiter;
import com.zenobase.json.Nodes;
import com.zenobase.tasks.RateLimiters;
import io.helidon.webclient.api.HttpClientResponse;
import io.helidon.webclient.api.WebClient;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.time.Duration;

public class FoursquareVenues {

	private static final RateLimiter RATE_LIMITER = RateLimiters.create(10);
	private static final WebClient CLIENT = WebClient.builder()
		.connectTimeout(Duration.ofSeconds(5))
		.readTimeout(Duration.ofSeconds(5))
		.build();

	private final String apiKey;
	private final String apiSecret;

	private final LoadingCache<String, FoursquareVenue> cache = CacheBuilder.newBuilder()
		.maximumSize(1000L)
		.expireAfterAccess(Duration.ofMinutes(5))
		.build(
			new CacheLoader<>() {
				@Override
				public FoursquareVenue load(String venueId) {
					try (var response = request(venueId)) {
						if (response.status().code() == 400) {
							return FoursquareVenue.UNKNOWN;
						}
						if (response.status().code() == 502) {
							try (var retry = request(venueId)) {
								return readVenue(venueId, retry);
							}
						}
						return readVenue(venueId, response);
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				}
			}
		);

	private static FoursquareVenue readVenue(String venueId, HttpClientResponse response) throws Exception {
		Preconditions.checkState(
			response.status().code() == 200,
			"Couldn't find venue <%s>: %s",
			venueId,
			response.status().code()
		);
		var body = response.as(String.class);
		var json = Nodes.read(body);
		return parse(json.path("response").path("venue"));
	}

	@Inject
	public FoursquareVenues(
		@Named("foursquare.api.key") String apiKey,
		@Named("foursquare.api.secret") String apiSecret
	) {
		this.apiKey = apiKey;
		this.apiSecret = apiSecret;
	}

	public FoursquareVenue find(String venueId) {
		return cache.getUnchecked(venueId);
	}

	private HttpClientResponse request(String venueId) {
		RATE_LIMITER.acquire();
		return CLIENT.get("https://api.foursquare.com/v2/venues/" + venueId)
			.queryParam("v", "20140206")
			.queryParam("client_id", apiKey)
			.queryParam("client_secret", apiSecret)
			.request();
	}

	private static FoursquareVenue parse(JsonNode node) {
		String id = node.path("id").textValue();
		String name = node.path("name").textValue();
		var venue = new FoursquareVenue(id, name);
		for (JsonNode categoryNode : node.path("categories")) {
			venue.addCategory(categoryNode.path("shortName").textValue());
		}
		return venue;
	}
}
