package com.zenobase.mcp;

import static com.zenobase.testing.ResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.inject.AbstractModule;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.Singleton;
import com.google.inject.name.Names;
import com.zenobase.auth.IdentityProvider;
import com.zenobase.auth.UserStateCache;
import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.auth.auth0.Auth0TokenValidator;
import com.zenobase.commands.CreateExternalClientCommand;
import com.zenobase.controllers.AuthorizationContext;
import com.zenobase.controllers.ControllerTestSupport;
import com.zenobase.models.ExternalClient;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.ExternalClientRepository;
import com.zenobase.services.CommandDispatcher;
import io.helidon.webclient.http1.Http1ClientResponse;
import io.helidon.webserver.http.HttpRouting;
import org.assertj.core.api.Assertions;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * {@link McpAuthFilter} with a real route table: path scoping (Helidon filters are global), the RFC 9728 challenge,
 * scope/suspension gating, first-client registration, and the {@link Authorization} handoff to the MCP handler.
 */
public class McpAuthFilterTest extends ControllerTestSupport {

	private static final String API_HOSTNAME = "https://api.zenobase.test";
	private static final String CHALLENGE =
		"Bearer resource_metadata=\"" + API_HOSTNAME + "/.well-known/oauth-protected-resource\"";

	private final AuthorizationContext authContext = mock(AuthorizationContext.class);
	private final ExternalClientRepository clients = mock(ExternalClientRepository.class);
	private final CommandDispatcher dispatcher = mock(CommandDispatcher.class);
	private final IdentityProvider identityProvider = mock(IdentityProvider.class);

	private final Identity user = new Identity("user-1");
	private final Identity clientId = new Identity("client-1");

	@Override
	protected Module module() {
		Auth0TokenValidator validator = Auth0Fixture.makeValidator(
			"https://api.zenobase.com",
			"https://api.zenobase.com/external"
		);
		return new AbstractModule() {
			@Override
			protected void configure() {
				bind(Auth0TokenValidator.class).toInstance(validator);
				bindConstant().annotatedWith(Names.named("api.hostname")).to(API_HOSTNAME);
				bind(AuthorizationContext.class).toInstance(authContext);
				bind(ExternalClientRepository.class).toInstance(clients);
				bind(CommandDispatcher.class).toInstance(dispatcher);
				bind(IdentityProvider.class).toInstance(identityProvider);
				bind(McpAuthFilter.class).in(Singleton.class);
			}
		};
	}

	@Override
	protected void routing(HttpRouting.Builder builder, Injector injector) {
		builder.addFilter(injector.getInstance(McpAuthFilter.class));
		builder.get("/status", (req, res) -> res.send("ok"));
		// Echo the principal the filter handed over, looked up the way McpAuth does.
		builder.post("/mcp", (req, res) ->
			res.send(
				req
					.context()
					.get(Authorization.class)
					.map(a -> a.getPrincipal().toString())
					.orElse("none")
			)
		);
	}

	@Test
	public void testNonMcpPathPassesThrough() {
		when(authContext.current(any())).thenReturn(null);
		try (Http1ClientResponse result = client.get("/status").request()) {
			assertThat(result).hasStatus(200);
		}
	}

	@Test
	public void testUnauthenticatedChallenged() {
		when(authContext.current(any())).thenReturn(null);
		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(401).hasHeader("WWW-Authenticate", CHALLENGE);
		}
		verify(dispatcher, never()).dispatch(any());
	}

	@Test
	public void testNonNormalizedMcpPathsAreGated() {
		// Routing matches on the normalized path, so the guard must too — otherwise these reach /mcp unchecked.
		when(authContext.current(any())).thenReturn(null);
		for (String path : new String[] { "/./mcp", "/mcp;a=b" }) {
			try (Http1ClientResponse result = client.post(path).submit("{}")) {
				assertThat(result).hasStatus(401);
			}
		}
	}

	@Test
	public void testFirstPartyTokenForbidden() {
		when(authContext.current(any())).thenReturn(new Authorization(user));
		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(403);
		}
	}

	@Test
	public void testSuspendedUserForbidden() {
		when(authContext.current(any())).thenReturn(external(clientId));
		when(authContext.userState(user)).thenReturn(UserStateCache.UserState.SUSPENDED);
		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(403);
		}
	}

	@Test
	public void testTokenWithoutClientChallenged() {
		when(authContext.current(any())).thenReturn(external(null));
		when(authContext.userState(user)).thenReturn(UserStateCache.UserState.ACTIVE);
		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(401).hasHeader("WWW-Authenticate", CHALLENGE);
		}
	}

	@Test
	public void testFirstObservationRegistersClientAndHandsOverAuthorization() {
		when(authContext.current(any())).thenReturn(external(clientId));
		when(authContext.userState(user)).thenReturn(UserStateCache.UserState.ACTIVE);
		when(identityProvider.getApplicationName(clientId)).thenReturn("Claude Desktop");

		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(200).hasContent("user-1");
		}
		ArgumentCaptor<CreateExternalClientCommand> command = ArgumentCaptor.forClass(
			CreateExternalClientCommand.class
		);
		verify(dispatcher).dispatch(command.capture());
		Assertions.assertThat(command.getValue().getClient().getName()).isEqualTo("Claude Desktop");
	}

	@Test
	public void testKnownClientNotRegisteredAgain() {
		when(authContext.current(any())).thenReturn(external(clientId));
		when(authContext.userState(user)).thenReturn(UserStateCache.UserState.ACTIVE);
		when(clients.find(user, clientId)).thenReturn(
			new ExternalClient(user, clientId, "Claude", DateTime.now(DateTimeZone.UTC))
		);
		try (Http1ClientResponse result = client.post("/mcp").submit("{}")) {
			assertThat(result).hasStatus(200);
		}
		verify(dispatcher, never()).dispatch(any());
	}

	private Authorization external(Identity client) {
		return new Authorization(user, client, Auth0TokenAuthorizer.EXTERNAL_SCOPE);
	}
}
