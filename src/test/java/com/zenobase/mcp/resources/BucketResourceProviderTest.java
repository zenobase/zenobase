package com.zenobase.mcp.resources;

import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.resource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.ConsentRequiredException;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.EventRepository;
import io.helidon.extensions.mcp.server.McpException;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

public class BucketResourceProviderTest {

	private final Authorization auth = new Authorization(new Identity("user-1"), new Identity("client-1"), "external");

	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);

	private final BucketResourceProvider provider = new BucketResourceProvider(events, enforcer);

	@Test
	public void testMetadata() {
		assertThat(provider.uri()).isEqualTo("zenobase://bucket/{bucket_id}");
		assertThat(provider.mediaType().text()).isEqualTo("application/json");
	}

	@Test
	public void testReadReturnsBucketWithSchema() {
		Bucket bucket = new Bucket("b1");
		bucket.setLabel("Weight");
		bucket.setDescription("kg measurements");
		when(enforcer.requireRead(auth, "b1")).thenReturn(bucket);
		when(events.fields("b1")).thenReturn(List.of());

		JsonObject result = parse(
			provider.resource(resource(auth, "{\"bucket_id\":\"b1\"}")).textContents().getFirst().text()
		);

		assertThat(result.getString("@id")).isEqualTo("b1");
		assertThat(result.getString("label")).isEqualTo("Weight");
		assertThat(result.getString("description")).isEqualTo("kg measurements");
		assertThat(result.getBoolean("archived")).isFalse();
		assertThat(result.containsKey("schema")).isTrue();
	}

	@Test
	public void testConsentRequiredRaisesMcpException() {
		when(enforcer.requireRead(auth, "b1")).thenThrow(new ConsentRequiredException("No access to b1", "https://x"));

		assertThatThrownBy(() -> provider.resource(resource(auth, "{\"bucket_id\":\"b1\"}")))
			.isInstanceOf(McpException.class)
			.hasMessageContaining("No access to b1");
	}

	@Test
	public void testRejectsMissingBucketId() {
		assertThatThrownBy(() -> provider.resource(resource(auth, "{}")))
			.isInstanceOf(McpException.class)
			.hasMessageContaining("bucket_id");
	}
}
