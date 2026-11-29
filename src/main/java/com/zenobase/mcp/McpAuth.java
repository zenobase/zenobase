package com.zenobase.mcp;

import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.oauth.Authorization;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpRequest;
import io.helidon.jsonrpc.core.JsonRpcError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pulls the request's {@link Authorization} out of {@link McpRequest#requestContext()}, where {@link McpAuthFilter}
 * registered it. Fails closed unless it is an {@code external}-scope token with a client, so tools stay safe even if a
 * request reaches them without passing the filter.
 */
public final class McpAuth {

	private static final Logger logger = LoggerFactory.getLogger(McpAuth.class);

	private McpAuth() {}

	public static Authorization require(McpRequest request) {
		Authorization auth = request.requestContext().get(Authorization.class).orElse(Authorization.NONE);
		if (!Auth0TokenAuthorizer.EXTERNAL_SCOPE.equals(auth.getScope()) || auth.getClient() == null) {
			logger.warn("Rejecting MCP request without an external-scope client token (scope={})", auth.getScope());
			throw new McpException(JsonRpcError.INVALID_REQUEST, "Unauthorized");
		}
		return auth;
	}
}
