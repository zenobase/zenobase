package com.zenobase.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.models.Bucket;
import com.zenobase.models.ExternalClient;
import com.zenobase.models.Identity;
import com.zenobase.models.Role;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.ExternalClientRepository;
import io.helidon.extensions.mcp.server.McpException;
import java.util.List;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

public class ConsentEnforcerTest {

	private static final String WEB_HOSTNAME = "https://zenobase.test";

	private final BucketRepository buckets = mock(BucketRepository.class);
	private final ExternalClientRepository clients = mock(ExternalClientRepository.class);
	private final ConsentEnforcer enforcer = new ConsentEnforcer(buckets, clients, WEB_HOSTNAME);

	private final Identity user = new Identity("user-1");
	private final Identity client = new Identity("client-1");
	private final Authorization auth = new Authorization(user, client, "external");

	@Test
	public void testReturnsBucketWhenGranted() {
		Bucket bucket = new Bucket("b1");
		bucket.addRole(user, Role.OWNER);
		when(buckets.find("b1")).thenReturn(bucket);
		when(clients.find(user, client)).thenReturn(connectedClient("b1"));

		assertThat(enforcer.requireRead(auth, "b1")).isSameAs(bucket);
	}

	@Test
	public void testBucketNotFoundRaisesInvalidParamsAsJsonRpcError() {
		when(buckets.find("b1")).thenReturn(null);
		assertThatThrownBy(() -> enforcer.requireRead(auth, "b1"))
			.isInstanceOf(McpException.class)
			.hasMessageContaining("Bucket not found: b1");
	}

	@Test
	public void testNoRoleRaisesConsentRequired() {
		Bucket bucket = new Bucket("b1");
		bucket.addRole(new Identity("someone-else"), Role.OWNER);
		when(buckets.find("b1")).thenReturn(bucket);

		assertThatThrownBy(() -> enforcer.requireRead(auth, "b1"))
			.isInstanceOf(ConsentRequiredException.class)
			.hasMessageContaining(WEB_HOSTNAME + "/#/settings");
	}

	@Test
	public void testUngrantedClientRaisesConsentRequired() {
		Bucket bucket = new Bucket("b1");
		bucket.addRole(user, Role.OWNER);
		when(buckets.find("b1")).thenReturn(bucket);
		when(clients.find(user, client)).thenReturn(null, connectedClient());

		for (int i = 0; i < 2; i++) {
			assertThatThrownBy(() -> enforcer.requireRead(auth, "b1"))
				.isInstanceOf(ConsentRequiredException.class)
				.hasMessageContaining("has not been granted");
		}
	}

	@Test
	public void testTokenWithoutClientRaisesConsentRequired() {
		Authorization authWithoutClient = new Authorization(user, null, "external");
		assertThatThrownBy(() -> enforcer.requireRead(authWithoutClient, "b1")).isInstanceOf(
			ConsentRequiredException.class
		);
	}

	private ExternalClient connectedClient(String... readableBuckets) {
		ExternalClient c = new ExternalClient(user, client, null, new DateTime(2026, 5, 1, 0, 0, DateTimeZone.UTC));
		c.setReadableBuckets(List.of(readableBuckets));
		return c;
	}
}
