package com.zenobase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.inject.AbstractModule;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.name.Names;
import com.zenobase.auth.IdentityProvider;
import com.zenobase.auth.UserStateCache;
import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.auth.auth0.Auth0TokenValidator;
import com.zenobase.controllers.AuthorizationContext;
import com.zenobase.controllers.ControllerTestSupport;
import com.zenobase.json.Nodes;
import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.GrantedBuckets;
import com.zenobase.mcp.McpAuthFilter;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.EventRepository;
import com.zenobase.repositories.ExternalClientRepository;
import com.zenobase.search.Search;
import com.zenobase.services.CommandDispatcher;
import io.helidon.http.HeaderNames;
import io.helidon.webclient.http1.Http1ClientResponse;
import io.helidon.webserver.http.HttpRouting;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * JSON-RPC through the real {@link McpAuthFilter} and {@link Routing#mcpServer} config: checks the advertised tools
 * and that the filter's {@link Authorization} reaches the tool handlers.
 */
public class McpRoutingTest extends ControllerTestSupport {

	private final Authorization auth = new Authorization(
		new Identity("user-1"),
		new Identity("client-1"),
		Auth0TokenAuthorizer.EXTERNAL_SCOPE
	);

	private final AuthorizationContext authContext = mock(AuthorizationContext.class);
	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);
	private final GrantedBuckets granted = mock(GrantedBuckets.class);

	@Override
	protected Module module() {
		Auth0TokenValidator validator = mock(Auth0TokenValidator.class);
		return new AbstractModule() {
			@Override
			protected void configure() {
				bind(Auth0TokenValidator.class).toInstance(validator);
				bindConstant().annotatedWith(Names.named("api.hostname")).to("https://api.zenobase.test");
				bind(AuthorizationContext.class).toInstance(authContext);
				bind(ExternalClientRepository.class).toInstance(mock(ExternalClientRepository.class));
				bind(CommandDispatcher.class).toInstance(mock(CommandDispatcher.class));
				bind(IdentityProvider.class).toInstance(mock(IdentityProvider.class));
				bind(EventRepository.class).toInstance(events);
				bind(ConsentEnforcer.class).toInstance(enforcer);
				bind(GrantedBuckets.class).toInstance(granted);
			}
		};
	}

	@Override
	protected void routing(HttpRouting.Builder builder, Injector injector) {
		builder.addFilter(injector.getInstance(McpAuthFilter.class));
		builder.addFeature(Routing.mcpServer(injector));
		when(authContext.current(any())).thenReturn(auth);
		when(authContext.userState(any())).thenReturn(UserStateCache.UserState.ACTIVE);
	}

	@Test
	public void testToolsList() {
		JsonObject result = rpc("tools/list", "{}");
		assertThat(result.getJsonArray("tools").getValuesAs(JsonObject.class))
			.extracting(tool -> tool.getString("name"))
			.containsExactlyInAnyOrder("buckets", "schema", "events", "stats", "histogram", "timeline", "terms");
	}

	@Test
	public void testToolCallSeesFilterAuthorization() {
		when(granted.list(auth)).thenReturn(new GrantedBuckets.Result(List.of(new Bucket("b1")), null));
		JsonObject result = rpc("tools/call", "{\"name\":\"buckets\",\"arguments\":{}}");
		assertThat(result.getBoolean("isError", false)).isFalse();
		assertThat(text(result)).contains("\"id\":\"b1\"");
	}

	@Test
	public void testFacetToolCall() {
		when(enforcer.requireRead(auth, "b1")).thenReturn(new Bucket("b1"));
		when(events.find(eq("b1"), any(Search.class))).thenReturn(Nodes.newObject("total", 7));
		JsonObject result = rpc(
			"tools/call",
			"{\"name\":\"stats\",\"arguments\":{\"bucket_id\":\"b1\",\"field\":\"weight\"}}"
		);
		assertThat(text(result)).isEqualTo("{\"total\":7}");
	}

	@Test
	public void testInitializeIncludesInstructions() {
		JsonObject result = rpc(
			"initialize",
			"{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}"
		);
		assertThat(result.getString("instructions")).contains("Call the `buckets` tool first");
	}

	@Test
	public void testGetNotAllowed() {
		try (
			Http1ClientResponse response = client.get("/mcp").header(HeaderNames.ACCEPT, "text/event-stream").request()
		) {
			assertThat(response.status().code()).isEqualTo(405);
		}
	}

	private JsonObject rpc(String method, String params) {
		String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}";
		try (
			Http1ClientResponse response = client
				.post("/mcp")
				.header(HeaderNames.CONTENT_TYPE, "application/json")
				.header(HeaderNames.ACCEPT, "application/json, text/event-stream")
				.submit(body)
		) {
			String text = response.as(String.class);
			assertThat(response.status().code()).as(text).isEqualTo(200);
			JsonObject envelope = Json.createReader(new StringReader(text)).readObject();
			assertThat(envelope.containsKey("error")).as(text).isFalse();
			return envelope.getJsonObject("result");
		}
	}

	private static String text(JsonObject result) {
		return result.getJsonArray("content").getJsonObject(0).getString("text");
	}
}
