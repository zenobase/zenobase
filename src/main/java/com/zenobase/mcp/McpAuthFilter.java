package com.zenobase.mcp;

import com.zenobase.auth.IdentityProvider;
import com.zenobase.auth.UserStateCache;
import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.auth.auth0.Auth0TokenValidator;
import com.zenobase.commands.CreateExternalClientCommand;
import com.zenobase.controllers.AuthorizationContext;
import com.zenobase.models.ExternalClient;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.ExternalClientRepository;
import com.zenobase.services.CommandDispatcher;
import io.helidon.http.HeaderNames;
import io.helidon.http.Method;
import io.helidon.http.Status;
import io.helidon.webserver.http.Filter;
import io.helidon.webserver.http.FilterChain;
import io.helidon.webserver.http.RoutingRequest;
import io.helidon.webserver.http.RoutingResponse;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates {@code /mcp} before Helidon MCP sees it: 401 with the RFC 9728 challenge for a missing token or one
 * without a client, 403 for a non-external scope or a suspended user. Records first-seen {@code (user, client)} pairs
 * and hands the {@link Authorization} to tools via the request context.
 */
public class McpAuthFilter implements Filter {

	private static final Logger logger = LoggerFactory.getLogger(McpAuthFilter.class);

	private final AuthorizationContext authContext;
	private final ExternalClientRepository clients;
	private final CommandDispatcher dispatcher;
	private final Auth0TokenValidator validator;
	private final IdentityProvider identityProvider;
	private final String apiHostname;

	@Inject
	public McpAuthFilter(
		AuthorizationContext authContext,
		ExternalClientRepository clients,
		CommandDispatcher dispatcher,
		Auth0TokenValidator validator,
		IdentityProvider identityProvider,
		@Named("api.hostname") String apiHostname
	) {
		this.authContext = authContext;
		this.clients = clients;
		this.dispatcher = dispatcher;
		this.validator = validator;
		this.identityProvider = identityProvider;
		this.apiHostname = apiHostname;
	}

	@Override
	public void filter(FilterChain chain, RoutingRequest req, RoutingResponse res) {
		// Filters are global; gate only /mcp, on the normalized path routing matches (so /./mcp can't bypass it).
		String path = req.prologue().uriPath().path();
		if (!path.equals("/mcp") && !path.startsWith("/mcp/")) {
			chain.proceed();
			return;
		}
		Authorization auth = authContext.current(req);
		if (auth == null) {
			challenge(res);
			return;
		}
		if (
			!Auth0TokenAuthorizer.EXTERNAL_SCOPE.equals(auth.getScope()) ||
			authContext.userState(auth.getPrincipal()) == UserStateCache.UserState.SUSPENDED
		) {
			res.status(Status.FORBIDDEN_403).send();
			return;
		}
		Identity client = auth.getClient();
		if (client == null) {
			challenge(res);
			return;
		}
		if (req.prologue().method().equals(Method.GET)) {
			// Stateless server: no server-to-client stream. Without this, Helidon MCP opens a legacy SSE session.
			res.header(HeaderNames.ALLOW, "POST");
			res.status(Status.METHOD_NOT_ALLOWED_405).send();
			return;
		}
		registerIfNew(auth.getPrincipal(), client);
		// Unclassified, so McpAuth can find it with requestContext().get(Authorization.class).
		req.context().register(auth);
		chain.proceed();
	}

	private void registerIfNew(Identity user, Identity client) {
		try {
			if (clients.find(user, client) == null) {
				String name = identityProvider.getApplicationName(client);
				ExternalClient record = new ExternalClient(user, client, name, DateTime.now(DateTimeZone.UTC));
				dispatcher.dispatch(new CreateExternalClientCommand(user, record));
			}
		} catch (RuntimeException e) {
			logger.warn("Couldn't register external client {} for user {}", client, user, e);
		}
	}

	private void challenge(RoutingResponse res) {
		if (validator.externalAudience() != null) {
			String metadataUrl = apiHostname + "/.well-known/oauth-protected-resource";
			res.header(HeaderNames.WWW_AUTHENTICATE, "Bearer resource_metadata=\"" + metadataUrl + "\"");
		}
		res.status(Status.UNAUTHORIZED_401).send();
	}
}
