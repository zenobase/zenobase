package com.zenobase.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import io.helidon.common.context.Context;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpRequest;
import org.junit.jupiter.api.Test;

public class McpAuthTest {

	@Test
	public void testExternalClientTokenAccepted() {
		Authorization auth = new Authorization(
			new Identity("user-1"),
			new Identity("client-1"),
			Auth0TokenAuthorizer.EXTERNAL_SCOPE
		);
		assertThat(McpAuth.require(request(auth))).isSameAs(auth);
	}

	@Test
	public void testAnonymousRejected() {
		assertThatThrownBy(() -> McpAuth.require(request(Authorization.NONE)))
			.isInstanceOf(McpException.class)
			.hasMessage("Unauthorized");
	}

	@Test
	public void testFirstPartyTokenRejected() {
		Authorization auth = new Authorization(new Identity("user-1"), new Identity("client-1"), null);
		assertThatThrownBy(() -> McpAuth.require(request(auth))).isInstanceOf(McpException.class);
	}

	private static McpRequest request(Authorization auth) {
		Context context = Context.create();
		context.register(auth);
		McpRequest request = mock(McpRequest.class);
		when(request.requestContext()).thenReturn(context);
		return request;
	}
}
